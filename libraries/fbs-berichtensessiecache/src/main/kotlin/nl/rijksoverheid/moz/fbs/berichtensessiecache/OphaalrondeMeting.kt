package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.Timer
import io.smallrye.mutiny.Multi
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnEvent
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.OphalenFout
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.OphalenGereed
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.Circuitstand
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnFault
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnResult
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hoe ophaalrondes verlopen, en per magazijn of het bereikbaar en snel genoeg is. Het label `magazijn`
 * is de OIN uit het register (publiek); over de ontvanger komt niets in een label.
 *
 * Op de globale registry, zoals [SessiecacheMeting]: deze library draait ook zonder registry-bean.
 */
internal object OphaalrondeMeting {

    enum class Rondeuitkomst(val label: String) {
        /** Elk magazijn leverde zijn berichten, ook als er geen enkel te bevragen was. Een afgekapte lijst telt hier mee. */
        VOLLEDIG("volledig"),
        GEDEELTELIJK("gedeeltelijk"),

        /** Geen enkel magazijn leverde, of de ronde strandde op de Profiel-service, de configuratie of de opslag. */
        MISLUKT("mislukt"),

        /** Geëindigd zonder resultaat omdat er niemand meer op wachtte: uitgelogd tijdens de ronde. */
        AFGEBROKEN("afgebroken"),
    }

    enum class Bevragingsuitkomst(val label: String) {
        GESLAAGD("geslaagd"),
        TIMEOUT("timeout"),

        /** Er kwam een antwoord, maar geen bruikbaar: een foutstatus, een doorverwijzing of een onleesbare body. */
        FOUTANTWOORD("foutantwoord"),
        ONBEREIKBAAR("onbereikbaar"),
        INTERNE_FOUT("interne_fout"),

        /** Niet bevraagd: de circuit breaker slaat het magazijn over. */
        OVERGESLAGEN("overgeslagen"),

        /** Niet bevraagd: het maximum aantal gelijktijdige bevragingen bleef bereikt, of een eigen fout brak de bevraging af. */
        GEEN_PLEK("geen_plek"),
    }

    /** Welk maximum een bevraging laat wachten: dat van haar eigen ronde, of dat van alle rondes samen. */
    enum class Grens(val label: String) { RONDE("ronde"), TOTAAL("totaal") }

    private val registry get() = Metrics.globalRegistry

    private val wachtenden = Grens.entries.associateWith { AtomicInteger(0) }

    /** Zet elke reeks bij de start klaar op 0, zodat een eerste fout als stijging zichtbaar is. */
    fun registreer(magazijnIds: Set<String>, stand: (String) -> Circuitstand) {
        Rondeuitkomst.entries.forEach(::rondeTimer)

        for (grens in Grens.entries) {
            wachttijdTimer(grens)

            vervangGauge("fbs.magazijn.bevraging.wachtend", "grens", grens.label, "Bevragingen die nu op een plek wachten") {
                wachtenden.getValue(grens).get().toDouble()
            }
        }

        for (magazijnId in magazijnIds) {
            Bevragingsuitkomst.entries.forEach { bevragingTeller(magazijnId, it) }
            duurTimer(magazijnId)

            vervangGauge("fbs.magazijn.circuit", "magazijn", magazijnId, "0 = normaal, 1 = op proef, 2 = overgeslagen") {
                stand(magazijnId).waarde.toDouble()
            }
        }
    }

    /**
     * Meet één ophaalronde, van het verzoek tot het slotevent. Leest de events mee in plaats van te
     * tellen waar een ronde kan stranden: elk van die plekken komt hier langs, ook een toekomstige.
     */
    fun ronde(start: () -> Multi<MagazijnEvent>): Multi<MagazijnEvent> {
        val begin = System.nanoTime()
        val gemeld = AtomicBoolean(false)

        fun meld(uitkomst: Rondeuitkomst) {
            if (gemeld.compareAndSet(false, true)) {
                rondeTimer(uitkomst).record(System.nanoTime() - begin, TimeUnit.NANOSECONDS)
            }
        }

        val events = try {
            start()
        } catch (fout: Exception) {
            // Een 409 is geen ronde: er loopt er al een voor deze ontvanger, en die telt zelf.
            if ((fout as? WebApplicationException)?.response?.status != CONFLICT) meld(Rondeuitkomst.MISLUKT)

            throw fout
        }

        return events
            .onItem().invoke { event -> uitkomstVan(event)?.let(::meld) }
            .onFailure().invoke { _ -> meld(Rondeuitkomst.MISLUKT) }
            .onTermination().invoke(Runnable { meld(Rondeuitkomst.AFGEBROKEN) })
    }

    fun bevraging(result: MagazijnResult) = bevragingTeller(result.magazijnId, uitkomstVan(result)).increment()

    /** De duur van een echte aanroep. Een overgeslagen magazijn duurt niets en zou het gemiddelde drukken. */
    fun duur(magazijnId: String, startNanos: Long) =
        duurTimer(magazijnId).record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS)

    fun wachtplek(grens: Grens) = Wachtplek(wachtenden.getValue(grens), wachttijdTimer(grens))

    /**
     * De plek van één bevraging in een wachtrij. Beide stappen werken hooguit één keer: krijgt een
     * wachtende zijn beurt terwijl de ronde wordt geannuleerd, dan verlaat hij de rij niet dubbel.
     */
    class Wachtplek(private val wachtenden: AtomicInteger, private val wachttijd: Timer) {
        private val sinds = System.nanoTime()
        private val fase = AtomicInteger(NIEUW)

        fun neem() {
            if (fase.compareAndSet(NIEUW, WACHT)) wachtenden.incrementAndGet()
        }

        fun verlaat() {
            if (fase.getAndSet(WEG) != WACHT) return

            wachtenden.decrementAndGet()
            wachttijd.record(System.nanoTime() - sinds, TimeUnit.NANOSECONDS)
        }

        private companion object {
            const val NIEUW = 0
            const val WACHT = 1
            const val WEG = 2
        }
    }

    private fun uitkomstVan(event: MagazijnEvent): Rondeuitkomst? = when (event) {
        is OphalenGereed -> when (event.geslaagd) {
            event.totaalMagazijnen -> Rondeuitkomst.VOLLEDIG
            0 -> Rondeuitkomst.MISLUKT
            else -> Rondeuitkomst.GEDEELTELIJK
        }
        is OphalenFout -> Rondeuitkomst.MISLUKT
        else -> null
    }

    private fun uitkomstVan(result: MagazijnResult): Bevragingsuitkomst = when (result) {
        is MagazijnResult.Success -> Bevragingsuitkomst.GESLAAGD
        is MagazijnResult.Failure -> when (result.fault) {
            MagazijnFault.TIMEOUT -> Bevragingsuitkomst.TIMEOUT
            MagazijnFault.HTTP_5XX, MagazijnFault.HTTP_4XX, MagazijnFault.HTTP_3XX,
            MagazijnFault.MALFORMED, MagazijnFault.OVERFLOW,
            -> Bevragingsuitkomst.FOUTANTWOORD
            MagazijnFault.NETWORK -> Bevragingsuitkomst.ONBEREIKBAAR
            MagazijnFault.INTERNAL_BUG -> Bevragingsuitkomst.INTERNE_FOUT
            MagazijnFault.CIRCUIT_OPEN -> Bevragingsuitkomst.OVERGESLAGEN
            MagazijnFault.OVERBELAST -> Bevragingsuitkomst.GEEN_PLEK
        }
    }

    private fun rondeTimer(uitkomst: Rondeuitkomst): Timer =
        Timer.builder("fbs.ophaalronde")
            .description("Ophaalrondes, van het verzoek tot het slotevent")
            .tag("uitkomst", uitkomst.label)
            .register(registry)

    private fun bevragingTeller(magazijnId: String, uitkomst: Bevragingsuitkomst): Counter =
        Counter.builder("fbs.magazijn.bevraging")
            .description("Bevragingen per magazijn in een ophaalronde")
            .tag("magazijn", magazijnId)
            .tag("uitkomst", uitkomst.label)
            .register(registry)

    private fun duurTimer(magazijnId: String): Timer =
        Timer.builder("fbs.magazijn.bevraging.duur")
            .description("Duur van een bevraging die het magazijn echt aanriep")
            .tag("magazijn", magazijnId)
            .register(registry)

    private fun wachttijdTimer(grens: Grens): Timer =
        Timer.builder("fbs.magazijn.bevraging.wachttijd")
            .description("Hoe lang bevragingen wachtten op een plek, alleen die moesten wachten")
            .tag("grens", grens.label)
            .register(registry)

    // De globale registry overleeft een live reload; `register` geeft dan de oude gauge terug, die de
    // vorige circuit breaker blijft lezen.
    private fun vervangGauge(naam: String, label: String, labelwaarde: String, uitleg: String, waarde: () -> Double) {
        registry.find(naam).tag(label, labelwaarde).gauge()?.let(registry::remove)

        Gauge.builder(naam) { waarde() }
            .description(uitleg)
            .tag(label, labelwaarde)
            .register(registry)
    }

    private const val CONFLICT = 409
}
