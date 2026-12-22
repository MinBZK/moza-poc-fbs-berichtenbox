package nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.quarkus.arc.Arc
import io.quarkus.vertx.http.runtime.CurrentVertxRequest
import io.quarkus.vertx.http.runtime.filters.Filters
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.common.profiel.ToestemmingGeweigerdException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Telt elke aanlevering met haar uitkomst, en meet de duur van de toestemmingscontrole.
 *
 * Geteld op de Vert.x-laag, vlak voor het antwoord de deur uit gaat: een te grote body, onleesbare
 * JSON en een geweigerd veld bereiken [AanleverResource] niet. De statuscode bepaalt de uitkomst, op
 * [markeer] na: een `403` of `503` van de Profiel-service komt met dezelfde code naar buiten als een
 * weigering van het magazijn zelf. Haakt de aanleveraar af vóór het antwoord, dan zijn er geen headers en
 * telt het einde van het verzoek.
 *
 * Alleen vaste labelwaarden: geen ontvanger, afzender of inhoud. Alles staat vanaf de start op 0,
 * anders ziet `increase()` het eerste geval niet.
 */
@ApplicationScoped
class AanleverMeting(
    private val registry: MeterRegistry,
    private val verzoek: CurrentVertxRequest,
) {

    enum class Uitkomst(val label: String) {
        OPGESLAGEN("opgeslagen"),
        TECHNISCHE_CONTROLE("technische_controle"),
        GEEN_TOESTEMMING("geen_toestemming"),
        ONGELDIGE_INVOER("ongeldige_invoer"),
        TE_GROOT("te_groot"),

        /** Een circuit staat open na herhaalde storingen; het bericht is niet opgeslagen. */
        TIJDELIJK_GEWEIGERD("tijdelijk_geweigerd"),

        /** De Profiel-service gaf geen bruikbaar antwoord, dus of er toestemming is, is onbekend. */
        TOESTEMMING_ONBEKEND("toestemming_onbekend"),
        INTERNE_FOUT("interne_fout"),

        /** De connection viel weg vóór het antwoord. De verwerking loopt door, dus het bericht kan opgeslagen zijn. */
        AFGEBROKEN("afgebroken"),
    }

    private enum class Controle(val label: String) {
        TOEGESTAAN("toegestaan"),
        GEWEIGERD("geweigerd"),
        MISLUKT("mislukt"),
    }

    fun registreer(@Observes filters: Filters) {
        Uitkomst.entries.forEach(::teller)
        Controle.entries.forEach(::timer)

        filters.register(
            { context ->
                if (isAanlevering(context)) telAan(context)

                context.next()
            },
            PRIORITEIT,
        )
    }

    private fun telAan(context: RoutingContext) {
        val geteld = AtomicBoolean()

        context.addHeadersEndHandler {
            if (geteld.compareAndSet(false, true)) teller(uitkomst(context)).increment()
        }

        context.addEndHandler {
            if (geteld.compareAndSet(false, true)) teller(Uitkomst.AFGEBROKEN).increment()
        }
    }

    /** Legt de uitkomst van het lopende verzoek vast waar de statuscode die niet eenduidig geeft. */
    fun markeer(uitkomst: Uitkomst) {
        // Buiten een HTTP-verzoek, zoals in een unittest, is er niets om te markeren.
        if (Arc.container()?.requestContext()?.isActive != true) return

        verzoek.current?.put(SLEUTEL, uitkomst)
    }

    /** Meet [controle] als geheel, dus met alle pogingen van de client, en markeert een afwijzing of een mislukte controle. */
    fun toestemmingscontrole(controle: () -> Unit) {
        val start = Timer.start(registry)
        var resultaat = Controle.MISLUKT

        try {
            controle()
            resultaat = Controle.TOEGESTAAN
        } catch (ex: ToestemmingGeweigerdException) {
            resultaat = Controle.GEWEIGERD
            throw ex
        } finally {
            start.stop(timer(resultaat))

            when (resultaat) {
                Controle.TOEGESTAAN -> Unit
                Controle.GEWEIGERD -> markeer(Uitkomst.GEEN_TOESTEMMING)
                Controle.MISLUKT -> markeer(Uitkomst.TOESTEMMING_ONBEKEND)
            }
        }
    }

    // JAX-RS negeert een matrixparameter (`;a=b`) bij het kiezen van de resource.
    private fun isAanlevering(context: RoutingContext): Boolean =
        context.request().method() == HttpMethod.POST &&
            context.normalizedPath().substringBefore(';').removeSuffix("/") == PAD

    private fun uitkomst(context: RoutingContext): Uitkomst {
        val gemarkeerd: Uitkomst? = context.get(SLEUTEL)

        return gemarkeerd ?: when (context.response().statusCode) {
            in GESLAAGD -> Uitkomst.OPGESLAGEN
            TE_GROOT -> Uitkomst.TE_GROOT
            in CLIENTFOUT -> Uitkomst.ONGELDIGE_INVOER
            else -> Uitkomst.INTERNE_FOUT
        }
    }

    private fun teller(uitkomst: Uitkomst): Counter =
        Counter.builder("fbs.aanlevering")
            .description("Aanleveringen per uitkomst")
            .tag("uitkomst", uitkomst.label)
            .register(registry)

    private fun timer(resultaat: Controle): Timer =
        Timer.builder("fbs.aanlevering.toestemmingscontrole")
            .description("Duur van de toestemmingscontrole bij de Profiel-service, met alle pogingen")
            .tag("uitkomst", resultaat.label)
            .register(registry)

    private companion object {
        const val PAD = "/api/v1/aanleveringen"

        const val SLEUTEL = "fbs.aanlevering.uitkomst"

        /** Vóór de grens op de bodygrootte van Quarkus, die zelf antwoordt en niet doorgeeft. */
        const val PRIORITEIT = 9_000

        const val TE_GROOT = 413

        val GESLAAGD = 200..299

        val CLIENTFOUT = 400..499
    }
}
