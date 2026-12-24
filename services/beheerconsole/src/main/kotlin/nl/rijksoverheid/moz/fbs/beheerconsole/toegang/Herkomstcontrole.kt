package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.vertx.core.http.HttpServerRequest
import jakarta.ws.rs.HttpMethod
import jakarta.ws.rs.container.ContainerRequestContext
import jakarta.ws.rs.container.ContainerRequestFilter
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.ext.Provider
import nl.rijksoverheid.moz.fbs.common.FoutBeschrijving
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import org.jboss.logging.Logger
import java.net.URI

/**
 * Laat een verzoek dat iets kan veranderen alleen door als het van de eigen schermen komt. De browser stuurt
 * het sessiecookie ook mee met een verzoek dat een andere site onder hetzelfde domein start: `SameSite` telt
 * die als dezelfde site.
 *
 * Twee eisen naast elkaar. De eigen header kan een andere site niet meesturen zonder CORS, en dat geeft het
 * portaal niet. `Origin` zet de browser zelf; hij hoort gelijk te zijn aan het adres waarop het portaal gevraagd
 * is. Zonder het schema: achter de ingress ziet het portaal `http`, terwijl de browser `https` zegt.
 */
@Provider
class Herkomstcontrole : ContainerRequestFilter {

    @field:Context
    lateinit var verzoek: HttpServerRequest

    override fun filter(context: ContainerRequestContext) {
        if (context.method in ALLEEN_LEZEN) return

        val origin = context.getHeaderString("Origin")

        val gebrek = when {
            context.getHeaderString(HEADER) != WAARDE -> "de header $HEADER ontbreekt of klopt niet"
            !eigenAdres(origin) -> "Origin '${kort(origin)}' hoort niet bij het adres '${kort(verzoek.authority()?.toString())}'"
            else -> null
        }

        if (gebrek != null) {
            // Achter een ingress die de Host niet doorgeeft, faalt elk verzoek; zonder deze regel is dat niet te vinden.
            log.warnf("Verzoek geweigerd, niet van de eigen schermen: %s", gebrek)

            throw FbsFoutException(Foutcode.GEEN_TOEGANG, Response.Status.FORBIDDEN, "Het verzoek komt niet van de schermen van dit portaal")
        }
    }

    private fun eigenAdres(origin: String?): Boolean {
        val herkomst = runCatching { URI(origin.orEmpty()) }.getOrNull() ?: return false
        val standaardpoort = STANDAARDPOORTEN[herkomst.scheme] ?: return false
        val eigen = verzoek.authority() ?: return false

        return herkomst.host.equals(eigen.host(), ignoreCase = true) && poort(herkomst.port, standaardpoort) == poort(eigen.port(), standaardpoort)
    }

    private fun kort(waarde: String?): String = FoutBeschrijving.saneer(waarde, MAX_IN_LOG)

    private fun poort(poort: Int, standaard: Int): Int = if (poort > 0) poort else standaard

    companion object {
        const val HEADER = "X-Beheerportaal"

        private const val WAARDE = "scherm"

        private const val MAX_IN_LOG = 200

        private val log = Logger.getLogger(Herkomstcontrole::class.java)

        private val ALLEEN_LEZEN = setOf(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS)

        private val STANDAARDPOORTEN = mapOf("http" to 80, "https" to 443)
    }
}
