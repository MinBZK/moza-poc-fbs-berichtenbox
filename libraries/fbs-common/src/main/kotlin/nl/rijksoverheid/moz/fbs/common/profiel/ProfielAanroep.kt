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
import org.eclipse.microprofile.config.ConfigProvider
import org.jboss.logging.Logger
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException

/**
 * De aanroep van de Profiel-service met een meting eromheen. Antwoord en exceptie gaan ongewijzigd door: wat een
 * fout betekent voor een aanlevering of een ophaalactie, beslist de aanroeper.
 */
object ProfielAanroep {

    private val log = Logger.getLogger(ProfielAanroep::class.java)

    /** Een keten van oorzaken kan in zichzelf teruglopen. */
    private const val MAX_OORZAKEN = 10

    private const val NIET_GEVONDEN = 404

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

            uitkomst = Aanroepuitkomst.GESLAAGD

            return partij
        } catch (ex: RuntimeException) {
            uitkomst = duidVeilig(ex)

            throw ex
        } finally {
            val duur = Duration.ofNanos(System.nanoTime() - start)

            Afhankelijkheidmeting.meet(Afhankelijkheidmeting.PROFIELSERVICE, uitkomst, duur, registry)
        }
    }

    /** Gaat het duiden zelf mis, dan hoort de aanroeper nog steeds de oorspronkelijke fout te krijgen. */
    private fun duidVeilig(ex: RuntimeException): Aanroepuitkomst = try {
        duid(ex, viaOutway())
    } catch (duidfout: RuntimeException) {
        log.warnf("Fout van de Profiel-service niet te duiden (%s)", duidfout.javaClass.simpleName)

        Aanroepuitkomst.KOPPELING_ONVERWACHT
    }

    internal fun duid(ex: RuntimeException, viaOutway: Boolean): Aanroepuitkomst = when (ex) {
        is WebApplicationException -> duidAntwoord(ex.response)
        is ProcessingException -> duidVerwerkingsfout(ex, viaOutway)
        else -> Aanroepuitkomst.KOPPELING_ONVERWACHT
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
            keten.any { it is JacksonException } -> Aanroepuitkomst.DIENST_ONLEESBAAR
            keten.any { it is SSLException } -> Aanroepuitkomst.KOPPELING_TLS_FOUT
            keten.any { it is ConnectException || it is UnknownHostException } -> Aanroepuitkomst.geenVerbinding(viaOutway)
            keten.any { it is TimeoutException || it is SocketTimeoutException } -> Aanroepuitkomst.DIENST_TIMEOUT
            else -> Aanroepuitkomst.DIENST_NETWERKFOUT
        }
    }

    private fun viaOutway(): Boolean =
        ConfigProvider.getConfig()
            .getOptionalValue(ProfielFscOutwayHeadersFilter.CONFIG_KEY, String::class.java)
            .filter { it.isNotBlank() }
            .isPresent
}
