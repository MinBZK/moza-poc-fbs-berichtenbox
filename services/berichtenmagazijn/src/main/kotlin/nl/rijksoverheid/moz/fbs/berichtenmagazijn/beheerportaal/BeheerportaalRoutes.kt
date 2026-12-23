package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import io.quarkus.vertx.http.ManagementInterface
import io.vertx.core.http.HttpHeaders
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import io.vertx.ext.web.handler.HttpException
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Aanmelding
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Aanmeldingenlijst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Instelling
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Instellingenlijst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.Wachtrij
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.Wachtrijstatus
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.WachtendeAanmelding
import nl.rijksoverheid.moz.fbs.common.SecurityHeaders
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.exception.Problem
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.net.URI
import java.util.UUID

/**
 * De beheerportaal-API van het magazijn, onder `<root>/beheerportaal/v1/` op de beheerpoort. Alleen
 * lezen, en zonder persoonsgegevens: het logboek dataverwerkingen draait op deze poort niet.
 *
 * De beheerpoort kent alleen Vert.x-routes, dus wat JAX-RS op de applicatiepoort doet, staat hier:
 * security-headers, `API-Version`, validatie van de invoer en fouten als problem+json. Het contract
 * staat in `beheerportaal/berichtenmagazijn-beheerportaal-api.yaml`; de contracttest houdt beide gelijk.
 * Het token is al gecontroleerd voordat een verzoek hier komt (`BeheerpoortBeveiliging`).
 */
@ApplicationScoped
class BeheerportaalRoutes(
    private val wachtrij: Wachtrij,
    private val instellingen: Instellingencontrole,
    private val json: ObjectMapper,
    @ConfigProperty(name = "quarkus.management.root-path", defaultValue = "/q") root: String,
) {

    private val log = Logger.getLogger(BeheerportaalRoutes::class.java)

    private val basis = listOf(root.trim('/'), "beheerportaal", "v1").filter { it.isNotEmpty() }.joinToString("/", "/")

    private val spec = checkNotNull(javaClass.classLoader.getResourceAsStream(SPEC)) { "$SPEC ontbreekt" }
        .use { ObjectMapper(YAMLFactory()).readTree(it) }

    private val apiVersie: String = spec.at("/info/version").textValue()

    fun registreer(@Observes beheer: ManagementInterface) {
        val router = beheer.router()

        router.route("$basis/*").handler(::zetHeaders)
        alleenLezen(beheer, "$basis/aanmeldingen", ::aanmeldingen)
        alleenLezen(beheer, "$basis/instellingen", ::instellingen)
        alleenLezen(beheer, "$basis/openapi.json") { antwoord(it, spec) }
        router.route("$basis/*").handler { probleem(it, NOT_FOUND, "Not Found", "Dit pad bestaat niet") }
    }

    /** Een `GET`-route die niet op de event loop draait, met een 405 voor elke andere methode. */
    private fun alleenLezen(beheer: ManagementInterface, pad: String, verwerk: (RoutingContext) -> Unit) {
        beheer.router().get(pad).blockingHandler({ gemaskeerd(it, verwerk) }, false)

        beheer.router().route(pad).handler { context ->
            context.response().putHeader(HttpHeaders.ALLOW, HttpMethod.GET.name())
            probleem(context, METHOD_NOT_ALLOWED, "Method Not Allowed", "Dit pad kent alleen GET")
        }
    }

    private fun aanmeldingen(context: RoutingContext) {
        val status = Wachtrijstatus.entries.firstOrNull { it.name == parameter(context, "status") }
        val pagina = getal(context, "page", 0, 0..MAX_PAGINA)
        val grootte = getal(context, "pageSize", STANDAARD_PAGINAGROOTTE, 1..MAX_PAGINAGROOTTE)

        // De melding noemt de parameter en de grenzen, nooit wat er binnenkwam.
        val fout = when {
            status == null -> "status is verplicht en is een van: " + Wachtrijstatus.entries.joinToString()
            pagina == null -> "page is een getal van 0 tot en met $MAX_PAGINA"
            grootte == null -> "pageSize is een getal van 1 tot en met $MAX_PAGINAGROOTTE"
            else -> null
        }

        if (fout != null || status == null || pagina == null || grootte == null) {
            probleem(context, BAD_REQUEST, "Bad Request", fout)

            return
        }

        val gelezen = wachtrij.lees(status, pagina, grootte)

        antwoord(
            context,
            Aanmeldingenlijst()
                .aanmeldingen(gelezen.aanmeldingen.map { it.naarModel() })
                .page(pagina)
                .pageSize(grootte)
                .totalElements(gelezen.totaal)
                .totalPages(Math.ceilDiv(gelezen.totaal, grootte.toLong())),
        )
    }

    private fun instellingen(context: RoutingContext) {
        val meldingen = instellingen.actief().map {
            Instelling()
                .code(Instelling.CodeEnum.fromValue(it.code))
                .soort(Instelling.SoortEnum.valueOf(it.soort.name))
                .instelling(it.instelling)
        }

        antwoord(context, Instellingenlijst().meldingen(meldingen))
    }

    /** De waarde als hij precies één keer meekomt; twee keer dezelfde parameter is geen geldige invoer. */
    private fun parameter(context: RoutingContext, naam: String): String? = context.queryParam(naam).singleOrNull()

    private fun getal(context: RoutingContext, naam: String, standaard: Int, bereik: IntRange): Int? {
        if (context.queryParam(naam).isEmpty()) return standaard

        return parameter(context, naam)?.toIntOrNull()?.takeIf { it in bereik }
    }

    private fun WachtendeAanmelding.naarModel(): Aanmelding = Aanmelding()
        .id(id)
        .doel(doel)
        .wachtSinds(wachtSinds)
        .pogingen(pogingen)
        .volgendePoging(volgendePoging)
        .oorzaak(oorzaak?.let { Aanmelding.OorzaakEnum.valueOf(it.name) })
        .httpStatus(httpStatus)

    private fun gemaskeerd(context: RoutingContext, verwerk: (RoutingContext) -> Unit) {
        try {
            verwerk(context)
        } catch (@Suppress("SwallowedException") ex: HttpException) {
            // Vert.x leest de query pas bij de eerste parameter, en gooit dit bij kapotte percent-codering.
            // De exceptie gaat niet mee: een fout van de aanroeper is geen storing.
            probleem(context, BAD_REQUEST, "Bad Request", "De query is niet te lezen")
        } catch (@Suppress("TooGenericExceptionCaught") ex: Exception) {
            // Het vangnet: zonder dit zou Vert.x een kale 500 geven, zonder id om op te zoeken.
            val errorId = UUID.randomUUID()

            log.errorf(Foutspoor.van(ex), "Beheerportaal-API: onverwachte fout errorId=%s", errorId)

            if (!context.response().ended()) {
                probleem(
                    context,
                    INTERNAL_SERVER_ERROR,
                    "Internal Server Error",
                    Foutcode.INTERNE_FOUT.uitleg,
                    URI.create("urn:uuid:$errorId"),
                )
            }
        }
    }

    private fun zetHeaders(context: RoutingContext) {
        context.addHeadersEndHandler {
            val headers = context.response().headers()

            SecurityHeaders.voorApi().forEach { (naam, waarde) -> headers.set(naam, waarde) }
            headers.set(SecurityHeaders.CACHE_CONTROL, SecurityHeaders.CACHE_CONTROL_DEFAULT)
            headers.set("API-Version", apiVersie)
        }

        context.next()
    }

    private fun antwoord(context: RoutingContext, inhoud: Any) {
        val body = json.writeValueAsString(inhoud)

        context.response().putHeader(HttpHeaders.CONTENT_TYPE, "application/json").end(body)
    }

    private fun probleem(context: RoutingContext, status: Int, titel: String, detail: String?, instance: URI? = null) {
        val probleem = Problem.of(titel, status, detail, instance, Foutcode.voorStatus(status).uri)

        context.response()
            .setStatusCode(status)
            .putHeader(HttpHeaders.CONTENT_TYPE, "application/problem+json")
            .end(json.writeValueAsString(probleem))
    }

    private companion object {
        const val SPEC = "beheerportaal/berichtenmagazijn-beheerportaal-api.yaml"

        const val STANDAARD_PAGINAGROOTTE = 20
        const val MAX_PAGINAGROOTTE = 100
        const val MAX_PAGINA = 100_000

        const val BAD_REQUEST = 400
        const val NOT_FOUND = 404
        const val METHOD_NOT_ALLOWED = 405
        const val INTERNAL_SERVER_ERROR = 500
    }
}
