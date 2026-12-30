package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import io.quarkus.vertx.http.ManagementInterface
import io.vertx.core.http.HttpHeaders
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import io.vertx.ext.web.handler.HttpException
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Aanlevering
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Aanmelding
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Aanmeldingenlijst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Afgehandeld
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Bestemming
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Handeling
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Handelingenlijst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Instelling
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Instellingenlijst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Logboekafwijking
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.Logboekafwijkingenlijst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.OpnieuwAangeboden
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerder
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerderscontrole
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerhandeling
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.BeheerhandelingOpslag
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerrol
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Afwijkingstatus
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.BewaardeAfwijking
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekwerklijst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.Publicatiedoel
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.Wachtrij
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.Wachtrijstatus
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.WachtendeAanmelding
import nl.rijksoverheid.moz.fbs.common.SecurityHeaders
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.exception.Problem
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.io.IOException
import java.net.URI
import java.util.UUID

/**
 * De beheerportaal-API van het magazijn, onder `<root>/beheerportaal/v1/` op de beheerpoort. Wat hij
 * laat lezen, bevat geen gegevens van ontvangers: het filter dat elk verzoek in het logboek zet, draait
 * op deze poort niet. Met de hand aanleveren verwerkt die wel, en legt dat zelf in het logboek vast.
 *
 * De beheerpoort kent alleen Vert.x-routes, dus wat JAX-RS op de applicatiepoort doet, staat hier:
 * security-headers, `API-Version`, validatie van de invoer en fouten als problem+json. Het contract
 * staat in `beheerportaal/berichtenmagazijn-beheerportaal-api.yaml`; de contracttest houdt beide gelijk.
 * Het token is al gecontroleerd voordat een verzoek hier komt (`BeheerpoortBeveiliging`).
 */
// Eén bron per route; groeperen geeft alleen een extra laag.
@Suppress("LongParameterList")
@ApplicationScoped
class BeheerportaalRoutes(
    private val wachtrij: Wachtrij,
    private val instellingen: Instellingencontrole,
    private val beheerders: Beheerderscontrole,
    private val handelingen: BeheerhandelingOpslag,
    private val metDeHand: MetDeHandAanleveren,
    private val werklijst: Logboekwerklijst,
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

        router.route("$basis/*").handler(::zetHeaders).failureHandler(::teGroot)
        route(beheer, HttpMethod.GET, "aanmeldingen", ::aanmeldingen)
        route(beheer, HttpMethod.POST, "aanmeldingen/_heraanbieden", ::opnieuwAanbieden)
        route(beheer, HttpMethod.GET, "instellingen", ::instellingen)
        route(beheer, HttpMethod.GET, "handelingen", ::handelingen)
        route(beheer, HttpMethod.GET, "logboekafwijkingen", ::logboekafwijkingen)
        route(beheer, HttpMethod.POST, "logboekafwijkingen/_afhandelen", ::afhandelen)
        route(beheer, HttpMethod.POST, "aanleveringen", ::aanlevering)
        route(beheer, HttpMethod.GET, "openapi.json") { antwoord(it, spec) }
        router.route("$basis/*").handler { probleem(it, NOT_FOUND, "Not Found", "Dit pad bestaat niet") }
    }

    /** Een route die niet op de event loop draait, met een 405 voor elke andere methode dan [methode]. */
    private fun route(beheer: ManagementInterface, methode: HttpMethod, naam: String, verwerk: (RoutingContext) -> Unit) {
        beheer.router().route(methode, "$basis/$naam").blockingHandler({ gemaskeerd(it, verwerk) }, false)

        beheer.router().route("$basis/$naam").handler { context ->
            context.response().putHeader(HttpHeaders.ALLOW, methode.name())
            probleem(context, METHOD_NOT_ALLOWED, "Method Not Allowed", "Dit pad kent alleen ${methode.name()}")
        }
    }

    private fun aanmeldingen(context: RoutingContext) {
        val status = status(context, Wachtrijstatus.entries) ?: return
        val (pagina, grootte) = paginering(context) ?: return
        val gelezen = wachtrij.lees(status, pagina, grootte)

        antwoord(
            context,
            Aanmeldingenlijst()
                .aanmeldingen(gelezen.aanmeldingen.map { it.naarModel() })
                .bestemmingen(gelezen.perDoel.map { Bestemming().doel(it.doel).aantal(it.aantal) })
                .page(pagina)
                .pageSize(grootte)
                .totalElements(gelezen.totaal)
                .totalPages(Math.ceilDiv(gelezen.totaal, grootte.toLong())),
        )
    }

    /** Het spoor zegt wie iets deed: alleen voor een beheerder of logboekinzage, en het magazijn controleert dat zelf. */
    private fun handelingen(context: RoutingContext) {
        beheerder(context, INZAGE_IN_HANDELINGEN, "Hiervoor is een rol nodig die meer mag dan meekijken") ?: return

        val (pagina, grootte) = paginering(context) ?: return
        val gelezen = handelingen.lees(pagina, grootte)

        antwoord(
            context,
            Handelingenlijst()
                .handelingen(gelezen.handelingen.map { it.naarModel() })
                .page(pagina)
                .pageSize(grootte)
                .totalElements(gelezen.totaal)
                .totalPages(Math.ceilDiv(gelezen.totaal, grootte.toLong())),
        )
    }

    private fun logboekafwijkingen(context: RoutingContext) {
        val status = status(context, Afwijkingstatus.entries) ?: return
        val (pagina, grootte) = paginering(context) ?: return
        val gelezen = werklijst.lees(status, pagina, grootte)

        antwoord(
            context,
            Logboekafwijkingenlijst()
                .afwijkingen(gelezen.afwijkingen.map { it.naarModel() })
                .page(pagina)
                .pageSize(grootte)
                .totalElements(gelezen.totaal)
                .totalPages(Math.ceilDiv(gelezen.totaal, grootte.toLong())),
        )
    }

    private fun afhandelen(context: RoutingContext) {
        val beheerder = beheerderMetJson(context) ?: return
        val id = body(context)?.path("id")?.takeIf { it.isIntegralNumber && it.canConvertToLong() }?.longValue()
        val nieuw = id?.let { werklijst.handelAf(beheerder, it) }

        if (nieuw == null) {
            probleem(context, BAD_REQUEST, "Bad Request", "id is verplicht en is een geval op de werklijst van dit magazijn")

            return
        }

        antwoord(context, Afgehandeld().wasAlAfgehandeld(!nieuw))
    }

    private fun aanlevering(context: RoutingContext) {
        val beheerder = beheerderMetJson(context) ?: return

        val bericht = try {
            metDeHand.leverAan(beheerder, context.body().buffer()?.bytes ?: ByteArray(0))
        } catch (ex: Exception) {
            val fout = metDeHand.weigering(ex)

            fout.getHeaderString(RETRY_AFTER)?.let { context.response().putHeader(RETRY_AFTER, it) }
            schrijf(context, fout.status, PROBLEEM, fout.entity)

            return
        }

        schrijf(context, CREATED, JSON, Aanlevering().berichtId(bericht.berichtId).publicatietijdstip(bericht.publicatietijdstip))
    }

    private fun opnieuwAanbieden(context: RoutingContext) {
        val beheerder = beheerderMetJson(context) ?: return
        val doel = doel(context)

        if (doel == null || !wachtrij.kent(doel)) {
            probleem(context, BAD_REQUEST, "Bad Request", "doel is verplicht en is een bestemming van dit magazijn")

            return
        }

        antwoord(context, OpnieuwAangeboden().aantal(wachtrij.biedOpnieuwAan(beheerder, doel)))
    }

    private fun doel(context: RoutingContext): Publicatiedoel? = try {
        body(context)?.path("doel")?.textValue()?.let(::Publicatiedoel)
    } catch (@Suppress("SwallowedException") ex: DomainValidationException) {
        null
    }

    private fun body(context: RoutingContext): JsonNode? = try {
        json.readTree(context.body().buffer()?.bytes ?: ByteArray(0))
    } catch (@Suppress("SwallowedException") ex: IOException) {
        // Een fout van de aanroeper, geen storing; de melding van Jackson citeert de invoer.
        null
    }

    /** De beheerder achter een verzoek met JSON dat iets verandert; `null` als dat niet klopt, en dan is het antwoord al gegeven. */
    private fun beheerderMetJson(context: RoutingContext): Beheerder? {
        val beheerder = beheerder(context, setOf(Beheerrol.BEHEERDER), "Hiervoor is de rol beheerder nodig") ?: return null
        val mediatype = context.request().getHeader(HttpHeaders.CONTENT_TYPE)?.substringBefore(';')?.trim()

        if (mediatype.equals("application/json", ignoreCase = true)) return beheerder

        probleem(context, UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type", "De body is geen application/json")

        return null
    }

    /** De beheerder achter het verzoek; `null` zonder een van de [rollen], en dan is het antwoord al gegeven. */
    private fun beheerder(context: RoutingContext, rollen: Set<Beheerrol>, weigering: String): Beheerder? {
        val beheerder = beheerders.stelVast(context.request().getHeader(BEHEERDER_TOKEN))

        if (beheerder != null && beheerder.rollen.any { it in rollen }) return beheerder

        // Het portaal laat zo'n verzoek zelf al niet door, dus dit is iemand die de poort rechtstreeks aanroept.
        if (beheerder != null) log.warnf("Beheerder %s heeft geen van de rollen %s: verzoek geweigerd", beheerder.sub, rollen)

        probleem(context, FORBIDDEN, "Forbidden", weigering)

        return null
    }

    /** Quarkus leest de body vóór de routes, en breekt af zodra hij te groot is; [zetHeaders] draait dan niet. */
    private fun teGroot(context: RoutingContext) {
        if (context.statusCode() == TE_GROOT) {
            headers(context)
            probleem(context, TE_GROOT, "Content Too Large", "Het verzoek is te groot")
        } else {
            context.next()
        }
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

    /** De gevraagde status; `null` als die ontbreekt of niet bestaat, en dan is het antwoord al gegeven. */
    private fun <S : Enum<S>> status(context: RoutingContext, mogelijk: List<S>): S? {
        val status = mogelijk.firstOrNull { it.name == parameter(context, "status") }

        if (status == null) probleem(context, BAD_REQUEST, "Bad Request", "status is verplicht en is een van: " + mogelijk.joinToString())

        return status
    }

    /** Pagina en paginagrootte; `null` als een van beide niet klopt, en dan is het antwoord al gegeven. */
    private fun paginering(context: RoutingContext): Pair<Int, Int>? {
        val pagina = getal(context, "page", 0, 0..MAX_PAGINA)
        val grootte = getal(context, "pageSize", STANDAARD_PAGINAGROOTTE, 1..MAX_PAGINAGROOTTE)

        if (pagina != null && grootte != null) return pagina to grootte

        // De melding noemt de parameter en de grenzen, nooit wat er binnenkwam.
        val fout = if (pagina == null) "page is een getal van 0 tot en met $MAX_PAGINA" else "pageSize is een getal van 1 tot en met $MAX_PAGINAGROOTTE"

        probleem(context, BAD_REQUEST, "Bad Request", fout)

        return null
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

    private fun Beheerhandeling.naarModel(): Handeling = Handeling()
        .id(id)
        .begonnenOp(begonnenOp)
        .beheerder(beheerder)
        .soort(Handeling.SoortEnum.valueOf(soort.name))
        .betreft(betreft)
        .uitkomst(Handeling.UitkomstEnum.valueOf(uitkomst.name))

    private fun BewaardeAfwijking.naarModel(): Logboekafwijking = Logboekafwijking()
        .id(id)
        .opgetredenOp(afwijking.opgetredenOp)
        .soort(Logboekafwijking.SoortEnum.valueOf(afwijking.soort.name))
        .betreft(afwijking.betreft)
        .afgehandeldOp(afgehandeldOp)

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
        headers(context)
        context.next()
    }

    private fun headers(context: RoutingContext) {
        context.addHeadersEndHandler {
            val headers = context.response().headers()

            SecurityHeaders.voorApi().forEach { (naam, waarde) -> headers.set(naam, waarde) }
            headers.set(SecurityHeaders.CACHE_CONTROL, SecurityHeaders.CACHE_CONTROL_DEFAULT)
            headers.set("API-Version", apiVersie)
        }
    }

    private fun antwoord(context: RoutingContext, inhoud: Any) = schrijf(context, OK, JSON, inhoud)

    private fun probleem(context: RoutingContext, status: Int, titel: String, detail: String?, instance: URI? = null) =
        schrijf(context, status, PROBLEEM, Problem.of(titel, status, detail, instance, Foutcode.voorStatus(status).uri))

    private fun schrijf(context: RoutingContext, status: Int, type: String, inhoud: Any) {
        val body = json.writeValueAsString(inhoud)

        context.response().setStatusCode(status).putHeader(HttpHeaders.CONTENT_TYPE, type).end(body)
    }

    private companion object {
        const val SPEC = "beheerportaal/berichtenmagazijn-beheerportaal-api.yaml"

        const val STANDAARD_PAGINAGROOTTE = 20
        const val MAX_PAGINAGROOTTE = 100
        const val MAX_PAGINA = 100_000

        /** Het token van de ingelogde beheerder; `Authorization` draagt dat van het portaal. */
        const val BEHEERDER_TOKEN = "X-Beheerder-Token"

        val INZAGE_IN_HANDELINGEN = setOf(Beheerrol.BEHEERDER, Beheerrol.LOGBOEKINZAGE)

        const val JSON = "application/json"
        const val PROBLEEM = "application/problem+json"
        const val RETRY_AFTER = "Retry-After"

        const val OK = 200
        const val CREATED = 201
        const val BAD_REQUEST = 400
        const val FORBIDDEN = 403
        const val NOT_FOUND = 404
        const val METHOD_NOT_ALLOWED = 405
        const val TE_GROOT = 413
        const val UNSUPPORTED_MEDIA_TYPE = 415
        const val INTERNAL_SERVER_ERROR = 500
    }
}
