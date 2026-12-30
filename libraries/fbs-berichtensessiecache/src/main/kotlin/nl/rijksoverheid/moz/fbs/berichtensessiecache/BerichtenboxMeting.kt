package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Metrics
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hoeveel berichtenboxen er openstaan, en hoe vaak een berichtenlijst direct uit de tijdelijke opslag kwam.
 * Alleen totalen: een telling per ontvanger zou laten zien wie er ingelogd is.
 *
 * Op de globale registry, zoals [SessiecacheMeting]: deze library draait ook zonder registry-bean.
 */
internal object BerichtenboxMeting {

    enum class Lijstuitkomst(val label: String) {
        GELEVERD("geleverd"),

        /** Er is nog geen ophaalronde geweest; de berichtenbox moet er eerst een starten. */
        NIET_OPGEHAALD("niet_opgehaald"),
        OPHALEN_BEZIG("ophalen_bezig"),
        OPHALEN_MISLUKT("ophalen_mislukt"),

        /** De opslag antwoordde niet of onleesbaar, of er ging iets onverwachts mis. */
        STORING("storing"),
    }

    private val open = AtomicInteger()

    /** Zet elke reeks bij de start klaar op 0, zodat ook de eerste als stijging zichtbaar is. */
    fun registreer() {
        Lijstuitkomst.entries.forEach(::teller)

        vervangGauge("fbs.berichtenbox.open", "Berichtenboxen die nu op deze instantie openstaan") { open.get().toDouble() }
    }

    /** Telt één berichtenbox als open, tot de teruggegeven functie wordt aangeroepen; vaker aanroepen telt niet. */
    fun geopend(): () -> Unit {
        val dicht = AtomicBoolean()
        open.incrementAndGet()

        return { if (dicht.compareAndSet(false, true)) open.decrementAndGet() }
    }

    /**
     * Telt alleen de eerste pagina: doorbladeren vraagt dezelfde lijst op, en zou het aandeel dat direct
     * geleverd werd te hoog maken.
     */
    fun <T> lijst(pagina: Int?, lees: () -> T): T {
        if ((pagina ?: 0) != 0) return lees()

        val resultaat = try {
            lees()
        } catch (fout: Exception) {
            teller(uitkomstVan(fout)).increment()

            throw fout
        }

        teller(Lijstuitkomst.GELEVERD).increment()

        return resultaat
    }

    private fun uitkomstVan(fout: Exception): Lijstuitkomst = when (fout) {
        is SessiecacheException.NogNietGevuld -> Lijstuitkomst.NIET_OPGEHAALD
        is SessiecacheException.OphalenBezig -> Lijstuitkomst.OPHALEN_BEZIG
        is SessiecacheException.OphalenMislukt -> Lijstuitkomst.OPHALEN_MISLUKT
        else -> Lijstuitkomst.STORING
    }

    private fun teller(uitkomst: Lijstuitkomst): Counter =
        Counter.builder("fbs.lijst.opgevraagd")
            .description("Opgevraagde berichtenlijsten, alleen de eerste pagina")
            .tag("uitkomst", uitkomst.label)
            .register(Metrics.globalRegistry)
}
