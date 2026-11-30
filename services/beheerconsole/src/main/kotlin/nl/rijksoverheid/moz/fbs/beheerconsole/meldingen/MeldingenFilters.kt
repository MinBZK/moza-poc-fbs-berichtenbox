package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import io.vertx.core.http.HttpServerRequest
import jakarta.ws.rs.container.ContainerRequestContext
import jakarta.ws.rs.container.ContainerResponseContext
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import org.jboss.logging.Logger
import org.jboss.resteasy.reactive.server.ServerRequestFilter
import org.jboss.resteasy.reactive.server.ServerResponseFilter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Het token van `POST /meldingen`, gecontroleerd vóórdat de body gelezen wordt: wie geen token heeft,
 * laat de console geen JSON parsen en krijgt altijd een 401, nooit eerst een 400. Op pad en methode
 * en niet met `@NameBinding`: dat werkt niet op de override-methodes van de gegenereerde interfaces.
 */
class MeldingenFilters(private val toegang: Meldingtoegang) {

    private val log = Logger.getLogger(MeldingenFilters::class.java)

    private val geweigerd = AtomicInteger()

    private val vorigeMelding = AtomicLong(0)

    @ServerRequestFilter(preMatching = true)
    fun eisToken(context: ContainerRequestContext, verzoek: HttpServerRequest) {
        if (context.method != "POST" || !context.uriInfo.path.trimEnd('/').endsWith("/meldingen")) return

        if (toegang.toegestaan(context.getHeaderString("Authorization"))) return

        meldWeigering(verzoek.remoteAddress()?.host() ?: "onbekend")

        throw FbsFoutException(Foutcode.GEEN_TOEGANG, Response.Status.UNAUTHORIZED, "Geen geldig token voor meldingen")
    }

    /** RFC 9110: een 401 noemt het schema waarmee het wel kan. De console kent alleen deze 401. */
    @ServerResponseFilter
    fun challenge(context: ContainerResponseContext) {
        if (context.status == Response.Status.UNAUTHORIZED.statusCode) {
            context.headers.putSingle("WWW-Authenticate", "Bearer realm=\"beheerconsole\"")
        }
    }

    // Hooguit één regel per minuut, met het aantal: anders bepaalt elke bezoeker zonder token hoe vol
    // de log loopt.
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
        val INTERVAL_NS = TimeUnit.MINUTES.toNanos(1)
    }
}
