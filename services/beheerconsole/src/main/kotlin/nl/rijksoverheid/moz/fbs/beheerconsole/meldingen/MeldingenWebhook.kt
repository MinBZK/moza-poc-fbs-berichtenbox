package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.vertx.http.ManagementInterface
import io.vertx.core.http.HttpHeaders
import io.vertx.core.json.JsonObject
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.validation.Validator
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.AlertmanagerBericht
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.AlertmanagerMelding
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.util.concurrent.Callable
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * `POST <root>/meldingen` op de beheerpoort: hier stuurt Alertmanager zijn webhook heen. Niet op de
 * publieke API, want die staat op ZAD achter een inlogmuur, en met die muur publiceert de Service
 * alleen de oauth2-proxy. De beheerpoort is een tweede poort van het component: die komt wel langs
 * de muur, en heeft geen publieke route. Het scherm leest met `GET /api/v1/meldingen`, achter de muur.
 *
 * Het token gaat vóór het parsen: zonder geldig token komt er altijd een 401, en wordt er geen JSON
 * gelezen. De body zelf leest Quarkus al in, begrensd door `quarkus.http.limits.max-body-size`.
 * Geen JAX-RS (de beheerpoort kent alleen Vert.x-routes), dus de foutantwoorden staan hier zelf.
 */
@ApplicationScoped
class MeldingenWebhook(
    private val register: Meldingenregister,
    private val toegang: Meldingtoegang,
    private val json: ObjectMapper,
    private val validator: Validator,
    @param:ConfigProperty(name = "quarkus.management.root-path", defaultValue = "/q") private val root: String,
) {

    private val log = Logger.getLogger(MeldingenWebhook::class.java)

    private val geweigerd = AtomicInteger()

    private val vorigeMelding = AtomicLong(0)

    fun registreer(@Observes beheer: ManagementInterface) {
        val pad = "/" + root.trim('/') + "/meldingen"

        beheer.router().post(pad).handler(::eisToken)
    }

    private fun eisToken(context: RoutingContext) {
        val verzoek = context.request()

        if (!toegang.toegestaan(verzoek.getHeader(HttpHeaders.AUTHORIZATION))) {
            meldWeigering(verzoek.remoteAddress()?.host() ?: "onbekend")
            context.response().putHeader("WWW-Authenticate", "Bearer realm=\"beheerconsole\"")
            probleem(context, UNAUTHORIZED, "geen-toegang", "Geen geldig token voor meldingen")

            return
        }

        if (verzoek.getHeader(HttpHeaders.CONTENT_TYPE)?.startsWith("application/json") != true) {
            probleem(context, UNSUPPORTED_MEDIA_TYPE, "ongeldig-verzoek", "De body is geen application/json")

            return
        }

        val inhoud = context.body().asString() ?: ""

        // Parsen, valideren en het register: niet op de event loop.
        context.vertx().executeBlocking(Callable { ontvang(context, inhoud) })
    }

    private fun ontvang(context: RoutingContext, inhoud: String) {
        val bericht = try {
            json.readValue(inhoud, AlertmanagerBericht::class.java)
        } catch (@Suppress("SwallowedException") e: Exception) {
            // De melding van Jackson noemt interne klassen; het schema staat in de spec.
            probleem(context, BAD_REQUEST, "ongeldig-verzoek", "Het bericht is geen geldig webhook-bericht van Alertmanager")

            return
        }

        val fout = fout(bericht)

        if (fout != null) {
            probleem(context, BAD_REQUEST, "ongeldig-verzoek", fout)

            return
        }

        val binnenkomend = bericht.alerts.orEmpty().map(::binnenkomend)

        register.ontvang(binnenkomend)
        log.infof("%d melding(en) ontvangen (%s)", binnenkomend.size, bericht.status.value())
        context.response().setStatusCode(NO_CONTENT).end()
    }

    /** Wat de bean-validatie niet ziet: lege elementen (geen @NotNull op de lijst) en de namen van labels. */
    private fun fout(bericht: AlertmanagerBericht?): String? {
        if (bericht == null) return "Het bericht is leeg"

        val schendingen = validator.validate(bericht)

        if (schendingen.isNotEmpty()) {
            return schendingen.joinToString("; ") { "${it.propertyPath}: ${it.message}" }
        }

        val meldingen = bericht.alerts.orEmpty()

        if (meldingen.any { it == null }) return "Een melding in 'alerts' is leeg"

        // De bean-validatie begrenst de waarden van labels en annotaties, niet hun namen.
        if (meldingen.any { m -> (m.labels.orEmpty().keys + m.annotations.orEmpty().keys).any { !NAAM.matches(it) } }) {
            return "Een label- of annotatienaam heeft niet de vorm van Prometheus"
        }

        return null
    }

    private fun binnenkomend(m: AlertmanagerMelding) = Meldingenregister.Binnenkomend(
        fingerprint = m.fingerprint,
        actief = m.status == AlertmanagerMelding.StatusEnum.FIRING,
        labels = m.labels.orEmpty(),
        annotaties = m.annotations.orEmpty(),
        begonnenOp = m.startsAt,
        geeindigdOp = m.endsAt,
    )

    private fun probleem(context: RoutingContext, status: Int, code: String, detail: String) {
        context.response()
            .setStatusCode(status)
            .putHeader(HttpHeaders.CONTENT_TYPE, "application/problem+json")
            .end(
                JsonObject()
                    .put("type", "urn:fbs:fout:$code")
                    .put("title", TITELS.getValue(status))
                    .put("status", status)
                    .put("detail", detail)
                    .encode(),
            )
    }

    // Hooguit één regel per minuut, met het aantal: anders bepaalt elke aanroeper zonder token hoe
    // vol de log loopt.
    private fun meldWeigering(adres: String) {
        val aantal = geweigerd.incrementAndGet()
        val nu = System.nanoTime()
        val vorige = vorigeMelding.get()

        if (vorige != 0L && nu - vorige < INTERVAL_NS) return

        if (!vorigeMelding.compareAndSet(vorige, nu)) return

        geweigerd.addAndGet(-aantal)
        log.warnf("Meldingen geweigerd: %d verzoek(en) zonder geldig token, laatst van %s", aantal, adres)
    }

    private companion object {
        const val NO_CONTENT = 204
        const val BAD_REQUEST = 400
        const val UNAUTHORIZED = 401
        const val UNSUPPORTED_MEDIA_TYPE = 415

        val TITELS = mapOf(
            BAD_REQUEST to "Bad Request",
            UNAUTHORIZED to "Unauthorized",
            UNSUPPORTED_MEDIA_TYPE to "Unsupported Media Type",
        )

        val INTERVAL_NS = TimeUnit.MINUTES.toNanos(1)

        /** De vorm van een labelnaam in Prometheus, begrensd op 100 tekens. */
        val NAAM = Regex("^[a-zA-Z_][a-zA-Z0-9_]{0,99}$")
    }
}
