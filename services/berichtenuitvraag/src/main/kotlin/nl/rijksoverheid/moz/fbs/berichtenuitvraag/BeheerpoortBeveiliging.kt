package nl.rijksoverheid.moz.fbs.berichtenuitvraag

import io.quarkus.vertx.http.ManagementInterface
import io.vertx.core.http.HttpHeaders
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang
import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang.Onderdeel
import nl.rijksoverheid.moz.fbs.common.Meldbegrenzer
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.util.Optional
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Laat op de beheerpoort alleen verzoeken door met een token dat voor dat pad geldt:
 * - op `/q/metrics` dat uit `fbs.beheerpoort.token` (`METRICS_AUTH_TOKEN`, van het platform) of uit
 *   `fbs.beheerpoort.extra-token` (`BEHEERPOORT_EXTRA_TOKEN`, voor een eigen Prometheus);
 * - onder `/q/beheerportaal` dat uit `fbs.beheerportaal.token` of, om zonder onderbreking te
 *   wisselen, uit `fbs.beheerportaal.token-volgend`. Alleen een dienst met een beheerportaal-API stelt die in.
 *
 * Op elk ander pad geldt geen enkel token. De regel zelf staat in [BeheerpoortToegang]. Een
 * geweigerd verzoek krijgt een kale 401 met `WWW-Authenticate: Bearer`, zonder body.
 *
 * Op de router van de beheerpoort, niet als [io.quarkus.vertx.http.runtime.filters.Filters]:
 * die bereiken alleen de applicatiepoort. De handler staat vóór elke route die een pad bedient,
 * zodat een pad dat later op de beheerpoort bijkomt dicht is tot het in [Onderdeel] staat.
 *
 * Per dienst en niet in fbs-common, om dezelfde reden als `SecurityHeadersRegistratie`: een
 * observer op een Vert.x-type in fbs-common zou elke consumer erven, ook die zonder HTTP-laag.
 * De kopieën in magazijn, uitvraag en stelselregister zijn identiek en moeten dat blijven.
 */
@ApplicationScoped
class BeheerpoortBeveiliging(
    @ConfigProperty(name = "fbs.beheerpoort.token") token: Optional<String>,
    @ConfigProperty(name = "fbs.beheerpoort.extra-token") extraToken: Optional<String>,
    @ConfigProperty(name = "fbs.beheerportaal.token") portaalToken: Optional<String>,
    @ConfigProperty(name = "fbs.beheerportaal.token-volgend") portaalTokenVolgend: Optional<String>,
    @param:ConfigProperty(name = "quarkus.management.root-path", defaultValue = "/q") private val root: String,
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
) {

    private class Token(val naam: String, val onderdeel: Onderdeel, val waarde: String)

    /** De zelfgekozen tokens die te kort zijn en daarom niet gelden. */
    private val teKort: List<String> = listOf(
        EXTRA_TOKEN to extraToken,
        PORTAAL_TOKEN to portaalToken,
        PORTAAL_TOKEN_VOLGEND to portaalTokenVolgend,
    ).filter { (_, waarde) -> BeheerpoortToegang.teKort(waarde.orElse(null), profiel) }.map { it.first }

    /** De geldende tokens met de naam van hun variabele, zodat de log zegt wélk token toegang gaf. */
    private val tokens: List<Token> = listOfNotNull(
        token("METRICS_AUTH_TOKEN", Onderdeel.MEETGEGEVENS, token),
        token(EXTRA_TOKEN, Onderdeel.MEETGEGEVENS, extraToken),
        token(PORTAAL_TOKEN, Onderdeel.BEHEERPORTAAL, portaalToken),
        token(PORTAAL_TOKEN_VOLGEND, Onderdeel.BEHEERPORTAAL, portaalTokenVolgend),
    )

    private fun token(naam: String, onderdeel: Onderdeel, waarde: Optional<String>): Token? =
        BeheerpoortToegang.ingesteld(listOf(waarde.orElse(null))).firstOrNull()
            ?.takeUnless { naam in teKort }
            ?.let { Token(naam, onderdeel, it) }

    /**
     * Per token `false` bij de start en na elke weigering die in de log kwam, zodat ook het herstel
     * na een verkeerd token zichtbaar is. Per token: met twee scrapers zou één vlag de geslaagde
     * scrape van de ene als herstel van de andere melden. Alleen na een gemelde weigering: anders
     * bepaalt een buur die tussen de scrapes door zonder token aanklopt, hoe vaak de regel verschijnt.
     */
    private val toegangGemeld = tokens.associate { it.naam to AtomicBoolean(false) }

    private val weigeringen = Meldbegrenzer(TimeUnit.MINUTES.toNanos(MELDINTERVAL_MINUTEN))

    fun registreer(@Observes beheer: ManagementInterface) {
        for (naam in teKort) {
            log.warnf(
                "%s: %s is korter dan %d tekens; de beheerpoort negeert het in profiel '%s'",
                BeheerpoortToegang.TOKEN_TE_KORT,
                naam,
                BeheerpoortToegang.MINIMALE_LENGTE_EIGEN_TOKEN,
                profiel,
            )
        }

        if (BeheerpoortToegang.dichtZonderToken(geheimen(Onderdeel.MEETGEGEVENS), profiel)) {
            log.warnf(
                "%s: geen METRICS_AUTH_TOKEN of BEHEERPOORT_EXTRA_TOKEN in profiel '%s'; de beheerpoort geeft geen meetgegevens " +
                    "tot het platform een token levert (op ZAD: de dienst metrics-scraper)",
                BeheerpoortToegang.TOKEN_ONTBREEKT,
                profiel,
            )
        }

        beheer.router().route().order(VOLGORDE).handler(::bewaak)
    }

    private fun geheimen(onderdeel: Onderdeel?): List<String> = tokens.filter { it.onderdeel == onderdeel }.map { it.waarde }

    private fun bewaak(context: RoutingContext) {
        val authorization = context.request().getHeader(HttpHeaders.AUTHORIZATION)
        val onderdeel = BeheerpoortToegang.onderdeel(context.normalizedPath(), root)
        val geldig = tokens.filter { it.onderdeel == onderdeel }

        // Een pad buiten de onderdelen volgt de poort als geheel: open zolang er geen enkel token is
        // (alleen in dev en test), anders dicht, want er is geen token dat er geldt.
        val zonderTokenOpen = if (onderdeel == null) tokens.isEmpty() else geldig.isEmpty()

        if (zonderTokenOpen && BeheerpoortToegang.toegestaan(emptyList(), authorization, profiel)) {
            context.next()

            return
        }

        val gevonden = BeheerpoortToegang.welk(geldig.map { it.waarde }, authorization)

        if (gevonden != null) {
            meldToegang(geldig[gevonden].naam)
            context.next()

            return
        }

        meldWeigering(context)
        context.response()
            .setStatusCode(UNAUTHORIZED)
            .putHeader(WWW_AUTHENTICATE, "Bearer")
            .end()
    }

    // Een regel bij de start en na elk gemeld herstel, als bewijs dat de scraper binnenkomt: van de
    // scrape zelf ziet de dienst verder niets.
    private fun meldToegang(naam: String) {
        if (toegangGemeld.getValue(naam).compareAndSet(false, true)) {
            log.infof("Beheerpoort: verzoek met een geldig token (%s) ontvangen (het eerste sinds de start of sinds een weigering)", naam)
        }
    }

    /**
     * Het adres van het verzoek dat de regel aanleidt, zodat te zien is of de scraper zelf een
     * verkeerd token stuurt of een buur aanklopt: een pod-adres, geen persoonsgegeven. De header en
     * het token komen nooit in de log.
     */
    private fun meldWeigering(context: RoutingContext) {
        weigeringen.gebeurtenis()?.let { aantal ->
            // Een weigering is aan geen token toe te schrijven: alle moeten hun herstel weer melden.
            toegangGemeld.values.forEach { it.set(false) }
            log.warnf(
                "%s: %d verzoek(en) op de beheerpoort zonder geldig bearer-token geweigerd sinds de vorige melding, " +
                    "laatst van %s",
                BeheerpoortToegang.GEWEIGERD,
                aantal,
                context.request().remoteAddress()?.host() ?: "onbekend",
            )
        }
    }

    private companion object {
        private val log = Logger.getLogger(BeheerpoortBeveiliging::class.java)

        /**
         * Vóór de handlers die op de beheerpoort een pad bedienen (`/q/metrics` en wat erbij komt).
         * Alleen de host-validatie, CORS en de body-handler van Quarkus staan eerder, en die leveren
         * geen inhoud.
         */
        private const val VOLGORDE = -1_000

        private const val EXTRA_TOKEN = "BEHEERPOORT_EXTRA_TOKEN"

        private const val PORTAAL_TOKEN = "BEHEERPORTAAL_TOKEN"

        private const val PORTAAL_TOKEN_VOLGEND = "BEHEERPORTAAL_TOKEN_VOLGEND"

        private const val UNAUTHORIZED = 401

        private const val WWW_AUTHENTICATE = "WWW-Authenticate"

        private const val MELDINTERVAL_MINUTEN = 10L
    }
}
