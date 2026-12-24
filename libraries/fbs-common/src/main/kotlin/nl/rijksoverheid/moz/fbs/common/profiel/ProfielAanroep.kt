package nl.rijksoverheid.moz.fbs.common.profiel

import com.fasterxml.jackson.core.JacksonException
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Metrics
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Aanroepuitkomst
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Afhankelijkheidmeting
import nl.rijksoverheid.moz.fbs.common.fsc.FscFoutcode
import nl.rijksoverheid.moz.fbs.common.fsc.ProfielFscOutwayHeadersFilter
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.eclipse.microprofile.config.ConfigProvider
import org.jboss.logging.Logger
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.ClosedChannelException
import java.security.GeneralSecurityException
import java.time.Duration
import java.util.Objects
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

/**
 * De aanroep van de Profiel-service met een meting eromheen. Antwoord en exceptie gaan ongewijzigd door: wat een
 * fout betekent voor een aanlevering of een ophaalactie, beslist de aanroeper. Twee uitzonderingen, zodat de
 * aanroeper ze als storing van de dienst herkent: een leeg antwoord (de client geeft `null` terug, ook al belooft
 * zijn type dat niet) en een afgebroken antwoord worden een [ProcessingException].
 */
object ProfielAanroep {

    private val log = Logger.getLogger(ProfielAanroep::class.java)

    /** Een keten van oorzaken kan in zichzelf teruglopen. */
    private const val MAX_OORZAKEN = 10

    private const val NIET_GEVONDEN = 404

    /**
     * De connection viel weg tijdens het antwoord; de client geeft die van Vert.x kaal door. Op naam, omdat
     * deze library ook zonder Vert.x moet laden.
     */
    private const val ANTWOORD_AFGEBROKEN = "io.vertx.core.http.HttpClosedException"

    /** Een weigering na de handshake (TLS 1.3): de REST-client bewaart daarvan alleen de tekst. */
    private const val TLS_FOUT_IN_TEKST = "javax.net.ssl.SSL"

    private const val NETWERK_ONBEREIKBAAR = "Network is unreachable"

    // Een RuntimeException en geen vaste lijst: welke de client gooit, hangt af van waar het misgaat.
    @Suppress("TooGenericExceptionCaught")
    fun haalPartij(
        client: ProfielServiceClient,
        aanvraag: PartijRequest,
        registry: MeterRegistry = Metrics.globalRegistry,
    ): PartijResponse {
        val start = System.nanoTime()
        var uitkomst = Aanroepuitkomst.KOPPELING_ONVERWACHT

        try {
            val partij = client.getPartij(aanvraag)

            // Een 204 of de body `null`. Geen `== null`: volgens het type kan dat niet, en dan waarschuwt de compiler.
            if (Objects.isNull(partij)) {
                log.error("Profiel-service gaf een leeg antwoord")

                throw ProcessingException("Profiel-service gaf een leeg antwoord")
            }

            uitkomst = Aanroepuitkomst.GESLAAGD

            return partij
        } catch (ex: RuntimeException) {
            uitkomst = duidVeilig(ex)

            throw if (ex.javaClass.name == ANTWOORD_AFGEBROKEN) ProcessingException(ex) else ex
        } finally {
            val duur = Duration.ofNanos(System.nanoTime() - start)

            Afhankelijkheidmeting.meet(Afhankelijkheidmeting.PROFIELSERVICE, uitkomst, duur, registry)
        }
    }

    /** Gaat het duiden zelf mis, dan hoort de aanroeper nog steeds de oorspronkelijke fout te krijgen. */
    private fun duidVeilig(ex: RuntimeException): Aanroepuitkomst = try {
        duid(ex, viaOutway())
    } catch (duidfout: RuntimeException) {
        log.warnf(Foutspoor.van(duidfout), "Fout van de Profiel-service niet te duiden")

        Aanroepuitkomst.KOPPELING_ONVERWACHT
    }

    internal fun duid(ex: RuntimeException, viaOutway: Boolean): Aanroepuitkomst = when (ex) {
        is WebApplicationException -> duidAntwoord(ex.response)
        is ProcessingException -> duidVerwerkingsfout(ex, viaOutway)
        else ->
            if (ex.javaClass.name == ANTWOORD_AFGEBROKEN) {
                Aanroepuitkomst.DIENST_NETWERKFOUT
            } else {
                Aanroepuitkomst.KOPPELING_ONVERWACHT
            }
    }

    private fun duidAntwoord(response: Response?): Aanroepuitkomst {
        if (response == null) return Aanroepuitkomst.KOPPELING_ONVERWACHT

        val foutcode = FscFoutcode.van(response.getHeaderString(FscFoutcode.HEADER))

        if (foutcode != null) {
            log.errorf("Profiel-service niet bereikt: FSC-foutcode %s (HTTP %d)", foutcode, response.status)
        } else if (response.status == NIET_GEVONDEN && isPartijZonderProfiel(response)) {
            return Aanroepuitkomst.GESLAAGD
        }

        return Aanroepuitkomst.vanStatus(response.status, foutcode)
    }

    /** De aanroeper leest de body hierna nog een keer; de REST-client van Quarkus bewaart hem daarvoor. */
    private fun isPartijZonderProfiel(response: Response): Boolean =
        ProfielNietGevonden.duidRespons(response) is Profiel404Duiding.PartijZonderProfiel

    private fun duidVerwerkingsfout(ex: ProcessingException, viaOutway: Boolean): Aanroepuitkomst {
        val keten = generateSequence<Throwable>(ex) { it.cause }.take(MAX_OORZAKEN).toList()

        // Volgorde: een connect-timeout is ook een ConnectException, en telt als geen verbinding.
        return when {
            // Zonder oorzaak kwam er wel een antwoord, maar geen bruikbaar: leeg, of HTML in plaats van JSON.
            keten.size == 1 || keten.any { it is JacksonException } -> Aanroepuitkomst.DIENST_ONLEESBAAR
            verbrokenTijdensHandshake(keten) -> Aanroepuitkomst.geenVerbinding(viaOutway)
            keten.any { it is SSLException || TLS_FOUT_IN_TEKST in it.message.orEmpty() } -> Aanroepuitkomst.KOPPELING_TLS_FOUT
            keten.any(::isGeenVerbinding) -> Aanroepuitkomst.geenVerbinding(viaOutway)
            keten.any { it is TimeoutException || it is SocketTimeoutException } -> Aanroepuitkomst.DIENST_TIMEOUT
            else -> Aanroepuitkomst.DIENST_NETWERKFOUT
        }
    }

    /** Een herstartende dienst of load balancer, geen fout in een certificaat. */
    private fun verbrokenTijdensHandshake(keten: List<Throwable>): Boolean =
        keten.any { it is SSLException } &&
            keten.any { it is ClosedChannelException } &&
            keten.none { it is GeneralSecurityException }

    private fun isGeenVerbinding(oorzaak: Throwable): Boolean = when (oorzaak) {
        is ConnectException, is UnknownHostException, is NoRouteToHostException -> true
        is SocketException -> NETWERK_ONBEREIKBAAR in oorzaak.message.orEmpty()
        else -> false
    }

    private fun viaOutway(): Boolean =
        ConfigProvider.getConfig()
            .getOptionalValue(ProfielFscOutwayHeadersFilter.CONFIG_KEY, String::class.java)
            .filter { it.isNotBlank() }
            .isPresent
}
