package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.narayana.jta.QuarkusTransactionException
import io.quarkus.runtime.StartupEvent
import io.quarkus.scheduler.Scheduled
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceException
import org.jboss.logging.Logger
import java.time.Clock
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * De achterstand van de outbox als meetwaarden: hoeveel aanmeldingen niet gepubliceerd zijn, en
 * hoe lang de oudste al had mogen gaan. Een stilgevallen publicatie valt zo op vóórdat ontvangers
 * merken dat er geen meldingen meer komen.
 *
 * `te_publiceren` telt alleen aanmeldingen waarvan het publicatietijdstip voorbij is: een bericht
 * dat volgende week gepubliceerd mag worden, is geen achterstand. De leeftijd loopt vanaf het moment
 * dat de aanmelding mocht gaan, ook tijdens een retry; na opnieuw aanbieden tot de eerste mislukte
 * poging vanaf het nieuwe moment. Voor `mislukt` is er alleen het aantal: die
 * rijen zijn terminaal, dus een leeftijd zegt niets over nu. Is het bericht verwijderd, dan telt de
 * mislukte aanmelding niet mee: die hoeft niemand meer te herstellen.
 *
 * Periodiek geteld en niet per scrape, zodat een scrape de database niet raakt. Elke pod telt
 * dezelfde tabel, dus over pods hoort `max()`, geen `sum()`. De labels zijn begrensd: `status` is
 * een van twee waarden, `doel` een geconfigureerde bestemming of [DownstreamClient.ONBEKEND_DOEL].
 */
@ApplicationScoped
class PublicatieAchterstand(
    private val registry: MeterRegistry,
    private val entityManager: EntityManager,
    private val config: PublicatieConfig,
    private val clock: Clock,
) {

    private val log = Logger.getLogger(PublicatieAchterstand::class.java)

    // In de constructor, niet bij de start: de scheduler kan al tellen voordat [registreer] draait.
    private val doelen: Set<String> = config.downstreams().keys + DownstreamClient.ONBEKEND_DOEL

    private val aantal: Map<Sleutel, AtomicLong> =
        GETELD.flatMap { status -> doelen.map { Sleutel(status, it) } }.associateWith { AtomicLong() }

    private val oudsteSeconden: Map<String, AtomicLong> = doelen.associateWith { AtomicLong() }

    private val gemetenOp = AtomicLong()

    private val mislukkingenOpRij = AtomicInteger()

    fun registreer(@Observes start: StartupEvent) {
        for ((sleutel, waarde) in aantal) {
            Gauge.builder("fbs.publicatie.achterstand", waarde) { it.get().toDouble() }
                .description("Aanmeldingen in de outbox die niet gepubliceerd zijn")
                .tags("status", sleutel.status.name.lowercase(), "doel", sleutel.doel)
                .register(registry)
        }

        for ((doel, waarde) in oudsteSeconden) {
            Gauge.builder("fbs.publicatie.achterstand.oudste", waarde) { it.get().toDouble() }
                .description("Hoe lang de oudste te publiceren aanmelding al had mogen gaan (0 = geen)")
                .baseUnit(SECONDEN)
                .tags("status", "te_publiceren", "doel", doel)
                .register(registry)
        }

        // Vanaf de start op 0, anders ziet increase() de eerste mislukking niet.
        for (doel in doelen) {
            for (oorzaak in Mislukoorzaak.entries) {
                tellerMislukt(doel, oorzaak)
                tellerOpnieuwGepland(doel, oorzaak)
            }
        }

        Gauge.builder("fbs.publicatie.achterstand.gemeten.op", gemetenOp) { it.get().toDouble() }
            .description("Laatste geslaagde telling van de achterstand, sinds 1970 (0 = nog geen)")
            .baseUnit(SECONDEN)
            .register(registry)
    }

    @Scheduled(
        every = "{magazijn.publicatie.achterstand.interval}",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
    )
    fun tel() = tel { QuarkusTransaction.requiringNew().call { telRijen() } }

    internal fun tel(teller: () -> List<Rij>) {
        // Een mislukte telling laat de vorige waarden staan; `gemeten.op` loopt dan achter, en
        // dat is het signaal. Een gesloten EntityManager bij het afsluiten valt onder dezelfde regel.
        try {
            zet(teller())
            mislukkingenOpRij.set(0)
        } catch (ex: PersistenceException) {
            meldMislukt(ex)
        } catch (ex: QuarkusTransactionException) {
            meldMislukt(ex)
        } catch (ex: IllegalStateException) {
            meldMislukt(ex)
        }
    }

    /** De eerste mislukking op rij met de volledige oorzaak; daarna, elke minuut per pod, alleen de kern. */
    private fun meldMislukt(ex: RuntimeException) {
        if (mislukkingenOpRij.getAndIncrement() == 0) {
            log.warnf(ex, "Telling van de publicatie-achterstand mislukt; vorige waarden blijven staan")
        } else {
            log.warnf("Telling van de publicatie-achterstand opnieuw mislukt: %s: %s", ex.javaClass.name, ex.message)
        }
    }

    /**
     * Een aanmelding die definitief mislukte. Een counter en geen gauge: de gauge `mislukt` daalt
     * als de retentie het bericht wist, en dan leest `increase()` een daling als reset.
     */
    fun definitiefMislukt(doel: String, oorzaak: Mislukoorzaak) =
        tellerMislukt(begrensd(doel), oorzaak).increment()

    /** Een mislukte poging waarna het magazijn de aanmelding opnieuw aanbiedt. */
    fun opnieuwGepland(doel: String, oorzaak: Mislukoorzaak) =
        tellerOpnieuwGepland(begrensd(doel), oorzaak).increment()

    private fun begrensd(doel: String): String = if (doel in doelen) doel else DownstreamClient.ONBEKEND_DOEL

    private fun tellerMislukt(doel: String, oorzaak: Mislukoorzaak): Counter =
        Counter.builder("fbs.publicatie.mislukt")
            .description("Aanmeldingen die definitief niet gepubliceerd zijn, per bestemming en oorzaak")
            .tags("doel", doel, "oorzaak", oorzaak.label)
            .register(registry)

    private fun tellerOpnieuwGepland(doel: String, oorzaak: Mislukoorzaak): Counter =
        Counter.builder("fbs.publicatie.opnieuw.gepland")
            .description("Mislukte pogingen waarna de aanmelding opnieuw aangeboden wordt, per bestemming en oorzaak")
            .tags("doel", doel, "oorzaak", oorzaak.label)
            .register(registry)

    /**
     * De query bevat geen parameters en geen persoonsgegevens. `now()` is de klok van de database;
     * `aangemaakt_op` komt van de pod die de rij plande, dus een klokverschil kan een leeftijd onder
     * nul geven. `GREATEST(0, ...)` vangt dat af.
     */
    internal fun telRijen(): List<Rij> {
        @Suppress("UNCHECKED_CAST")
        val rijen = entityManager
            .createNativeQuery(
                """
                SELECT d.status, d.doel, COUNT(*),
                       GREATEST(0, EXTRACT(EPOCH FROM now() - MIN($MOCHT_SINDS)))
                FROM publicatie_deliveries d
                JOIN berichten b ON b.id = d.bericht_db_id
                WHERE (d.status = 'MISLUKT' AND b.verwijderd_op IS NULL)
                   OR (d.status = 'TE_PUBLICEREN' AND b.publicatietijdstip <= now())
                GROUP BY d.status, d.doel
                """.trimIndent(),
            )
            .resultList as List<Array<Any?>>

        return rijen.map { rij ->
            Rij(
                status = DeliveryStatus.valueOf(rij[0] as String),
                doel = rij[1] as String,
                aantal = (rij[2] as Number).toLong(),
                oudsteSeconden = (rij[3] as Number).toLong(),
            )
        }
    }

    /** Een combinatie zonder rijen gaat naar 0, anders blijft een opgeloste achterstand zichtbaar. */
    internal fun zet(rijen: List<Rij>) {
        val perSleutel = rijen.groupBy { Sleutel(it.status, begrensd(it.doel)) }

        for ((sleutel, waarde) in aantal) {
            val groep = perSleutel[sleutel].orEmpty()

            waarde.set(groep.sumOf { it.aantal })

            if (sleutel.status == DeliveryStatus.TE_PUBLICEREN) {
                oudsteSeconden.getValue(sleutel.doel).set(groep.maxOfOrNull { it.oudsteSeconden } ?: 0)
            }
        }

        gemetenOp.set(clock.instant().epochSecond)
    }

    internal data class Rij(val status: DeliveryStatus, val doel: String, val aantal: Long, val oudsteSeconden: Long)

    private data class Sleutel(val status: DeliveryStatus, val doel: String)

    companion object {
        /**
         * Vanaf wanneer aanmelding `d` van bericht `b` weg mocht. Opnieuw aangeboden aanmeldingen tellen vanaf hun
         * nieuwe beurt, anders lijkt de publicatie na elke grote storing stil te staan; mislukt die beurt, dan telt
         * de hele wachttijd weer.
         */
        internal const val MOCHT_SINDS =
            "GREATEST(d.aangemaakt_op, b.publicatietijdstip, CASE WHEN d.pogingen = 0 THEN LEAST(d.volgende_poging, now()) END)"

        private val GETELD = listOf(DeliveryStatus.TE_PUBLICEREN, DeliveryStatus.MISLUKT)

        /** Prometheus plakt de eenheid achter de naam: `..._oudste_seconds`. */
        private const val SECONDEN = "seconds"
    }
}
