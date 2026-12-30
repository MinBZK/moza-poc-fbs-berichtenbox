package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.quarkus.vertx.http.runtime.CurrentVertxRequest
import io.quarkus.vertx.http.runtime.filters.Filters
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wat ondernemers met hun berichten doen: elke handeling telt één keer, met haar duur en uitkomst.
 *
 * Gemeten op de Vert.x-laag, vlak voor het antwoord de deur uit gaat: een geweigerde sessie bereikt de
 * resource niet, en een schrijffout van het logboek treedt pas op nadat de methode klaar is. Een bijlage die
 * streamt, is op dat moment nog onderweg; die rondt [BijlageDoorgifte] af via [streamt].
 *
 * Bewust zonder magazijn in de labels: hoe het doorsturen per magazijn gaat, meet [DoorstuurMeting].
 */
@ApplicationScoped
class HandelingMeting(
    private val registry: MeterRegistry,
    private val verzoek: CurrentVertxRequest,
) {

    enum class Handeling(val label: String) {
        BERICHT_OPENEN("bericht_openen"),
        BIJLAGE_DOWNLOADEN("bijlage_downloaden"),
        STATUS_WIJZIGEN("status_wijzigen"),

        /** Ook als het verzoek tegelijk de leesstatus wijzigt. */
        BERICHT_VERPLAATSEN("bericht_verplaatsen"),
        BERICHT_VERWIJDEREN("bericht_verwijderen"),
    }

    enum class Uitkomst(val label: String) {
        GESLAAGD("geslaagd"),

        /** Een 4xx: bijvoorbeeld een verlopen sessie, of een bericht dat er niet (meer) is. */
        GEWEIGERD("geweigerd"),

        /** Een storing bij ons of bij het magazijn (5xx, of een bijlage die halverwege afbrak). */
        MISLUKT("mislukt"),

        /**
         * Het antwoord kwam niet af, zonder fout van het magazijn: de afnemer was weg of las te lang niet, of de
         * overdracht werd onderbroken.
         */
        AFGEBROKEN("afgebroken"),
    }

    private class Lopend(@Volatile var handeling: Handeling) {
        val sinds: Long = System.nanoTime()
        val gemeld = AtomicBoolean()

        @Volatile
        var streamt = false
    }

    fun registreer(@Observes filters: Filters) {
        for (handeling in Handeling.entries) {
            Uitkomst.entries.forEach { timer(handeling, it) }
        }

        filters.register(
            { context ->
                handelingVan(context)?.let { volg(context, Lopend(it)) }

                context.next()
            },
            PRIORITEIT,
        )
    }

    /** De methode en het pad zeggen niet of een wijziging de status of de map betreft; dat staat in de body. */
    fun verplaatst() {
        verzoek.current?.get<Lopend>(LOPEND)?.handeling = Handeling.BERICHT_VERPLAATSEN
    }

    /**
     * Meldt dat het antwoord op [context] na de headers nog streamt. De aanroeper geeft de uitkomst door via het
     * resultaat; alleen de eerste telt.
     */
    fun streamt(context: RoutingContext): (Uitkomst) -> Unit {
        // Een HEAD-verzoek is geen handeling en heeft dus niets lopen.
        val lopend = context.get<Lopend>(LOPEND) ?: return {}
        lopend.streamt = true

        return { uitkomst -> meld(lopend, uitkomst) }
    }

    private fun volg(context: RoutingContext, lopend: Lopend) {
        context.put(LOPEND, lopend)

        context.addHeadersEndHandler {
            val uitkomst = uitkomstVan(context.response().statusCode)

            if (uitkomst != Uitkomst.GESLAAGD || !lopend.streamt) meld(lopend, uitkomst)
        }

        context.addEndHandler { meld(lopend, Uitkomst.AFGEBROKEN) }
    }

    private fun meld(lopend: Lopend, uitkomst: Uitkomst) {
        if (!lopend.gemeld.compareAndSet(false, true)) return

        timer(lopend.handeling, uitkomst).record(System.nanoTime() - lopend.sinds, TimeUnit.NANOSECONDS)
    }

    private fun uitkomstVan(status: Int): Uitkomst = when (status) {
        in GESLAAGD -> Uitkomst.GESLAAGD
        in CLIENTFOUT -> Uitkomst.GEWEIGERD
        else -> Uitkomst.MISLUKT
    }

    private fun handelingVan(context: RoutingContext): Handeling? {
        val pad = context.normalizedPath()
        val methode = context.request().method()

        return when {
            methode == HttpMethod.GET && BIJLAGE.matches(pad) -> Handeling.BIJLAGE_DOWNLOADEN
            !BERICHT.matches(pad) -> null
            methode == HttpMethod.GET -> Handeling.BERICHT_OPENEN
            methode == HttpMethod.PATCH -> Handeling.STATUS_WIJZIGEN
            methode == HttpMethod.DELETE -> Handeling.BERICHT_VERWIJDEREN
            else -> null
        }
    }

    private fun timer(handeling: Handeling, uitkomst: Uitkomst): Timer =
        Timer.builder("fbs.handeling")
            .description("Handelingen van ondernemers op een bericht, van het verzoek tot het antwoord")
            .tag("handeling", handeling.label)
            .tag("uitkomst", uitkomst.label)
            .register(registry)

    private companion object {
        const val LOPEND = "fbs.handeling"

        /** Na de security-headers (10.000), maar vóór alles wat zelf kan antwoorden, zoals de grens op de bodygrootte van Quarkus. */
        const val PRIORITEIT = 9_000

        // Alleen een geldig id: onder `/berichten/` staan ook `_ophalen`, `_zoeken` en `_volgen`.
        const val ID = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"

        val BERICHT = Regex("/api/v1/berichten/$ID/?")

        val BIJLAGE = Regex("/api/v1/berichten/$ID/bijlagen/$ID/?")

        val GESLAAGD = 200..299

        val CLIENTFOUT = 400..499
    }
}
