package nl.rijksoverheid.moz.fbs.common.profiel

import com.fasterxml.jackson.core.JsonParseException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.netty.handler.codec.PrematureChannelClosureException
import io.vertx.core.http.HttpClosedException
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Aanroepuitkomst
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Afhankelijkheidmeting
import nl.rijksoverheid.moz.fbs.testhulp.ongeldigeHttp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.ClosedChannelException
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLHandshakeException

class ProfielAanroepTest {

    private val registry = SimpleMeterRegistry()

    private val aanvraag = PartijRequest("BSN", "999993653")

    private fun client(antwoord: () -> PartijResponse) = object : ProfielServiceClient {
        override fun getPartij(partijRequest: PartijRequest): PartijResponse = antwoord()
    }

    private fun geteld(): List<Pair<String?, String?>> =
        registry.find(Afhankelijkheidmeting.METER)
            .tag("afhankelijkheid", Afhankelijkheidmeting.PROFIELSERVICE)
            .timers()
            .filter { it.count() > 0 }
            .map { it.id.getTag("kant") to it.id.getTag("oorzaak") }

    @Test
    fun `een antwoord gaat ongewijzigd door en telt als geslaagd`() {
        val partij = PartijResponse()

        assertSame(partij, ProfielAanroep.haalPartij(client { partij }, aanvraag, registry))
        assertEquals(listOf("geen" to "geen"), geteld())
    }

    @Test
    fun `een fout gaat ongewijzigd door en telt een keer`() {
        val fout = WebApplicationException(Response.status(503).build())

        val gegooid = assertThrows(WebApplicationException::class.java) {
            ProfielAanroep.haalPartij(client { throw fout }, aanvraag, registry)
        }

        assertSame(fout, gegooid)
        assertEquals(listOf("dienst" to "http_fout"), geteld())
    }

    @Test
    fun `gaat het duiden zelf mis, dan krijgt de aanroeper de oorspronkelijke fout`() {
        val fout = object : WebApplicationException(Response.status(503).build()) {
            override fun getResponse(): Response = throw IllegalStateException("antwoord al gesloten")
        }

        val gegooid = assertThrows(WebApplicationException::class.java) {
            ProfielAanroep.haalPartij(client { throw fout }, aanvraag, registry)
        }

        assertSame(fout, gegooid)
        assertEquals(listOf("koppeling" to "onverwacht"), geteld())
    }

    @Test
    fun `de duur van de aanroep telt mee, ook als hij mislukt`() {
        val traag = { fout: RuntimeException? ->
            client {
                Thread.sleep(WACHTTIJD_MS)

                if (fout != null) throw fout

                PartijResponse()
            }
        }

        ProfielAanroep.haalPartij(traag(null), aanvraag, registry)
        assertThrows(IllegalStateException::class.java) {
            ProfielAanroep.haalPartij(traag(IllegalStateException("x")), aanvraag, registry)
        }

        val gemeten = registry.find(Afhankelijkheidmeting.METER).timers().filter { it.count() > 0 }

        assertEquals(2, gemeten.size)
        assertTrue(gemeten.all { it.totalTime(TimeUnit.MILLISECONDS) >= WACHTTIJD_MS })
    }

    // Met een grant-hash loopt het verkeer via de eigen outway: geen verbinding is dan onze storing.
    @ParameterizedTest
    @CsvSource("hash, koppeling", "' ', dienst", ", dienst")
    fun `de ingestelde grant-hash bepaalt aan wie geen verbinding ligt`(hash: String?, kant: String) {
        hash?.let { System.setProperty(GRANT_HASH, it) }

        try {
            assertThrows(ProcessingException::class.java) {
                ProfielAanroep.haalPartij(client { throw ProcessingException(ConnectException("x")) }, aanvraag, registry)
            }
        } finally {
            System.clearProperty(GRANT_HASH)
        }

        assertEquals(listOf(kant to "netwerkfout"), geteld())
    }

    @Test
    fun `een afgebroken of ongeldig antwoord wordt een ProcessingException en telt als netwerkfout`() {
        listOf(HttpClosedException("weg"), PrematureChannelClosureException("weg"), ongeldigeHttp()).forEach { fout ->
            val gegooid = assertThrows(ProcessingException::class.java) {
                ProfielAanroep.haalPartij(client { throw fout }, aanvraag, registry)
            }

            assertSame(fout, gegooid.cause)
        }

        assertEquals(3, registry.find(Afhankelijkheidmeting.METER).tags("kant", "dienst", "oorzaak", "netwerkfout").timer()?.count()?.toInt())
    }

    @Test
    fun `een antwoord dat geen partij oplevert, is onleesbaar`() {
        assertEquals(
            Aanroepuitkomst.DIENST_ONLEESBAAR,
            ProfielAanroep.duid(ProcessingException("Response could not be mapped"), viaOutway = true),
        )
    }

    @ParameterizedTest
    @MethodSource("verwerkingsfouten")
    fun `de oorzaak onder een verwerkingsfout bepaalt de uitkomst`(
        oorzaak: Throwable,
        viaOutway: Boolean,
        verwacht: Aanroepuitkomst,
    ) {
        assertEquals(verwacht, ProfielAanroep.duid(ProcessingException(oorzaak), viaOutway))
        assertEquals(verwacht, ProfielAanroep.duid(ProcessingException(IOException(oorzaak)), viaOutway))
    }

    @Test
    fun `een foutcode van de outway gaat voor op de status`() {
        val antwoord = Response.status(400).header("Fsc-Error-Code", "UNKNOWN_GRANT_HASH_IN_HEADER").build()

        assertEquals(
            Aanroepuitkomst.KOPPELING_FSC_FOUT,
            ProfielAanroep.duid(WebApplicationException(antwoord), viaOutway = true),
        )
    }

    @Test
    fun `een fout uit onze eigen code telt als onverwacht`() {
        assertEquals(
            Aanroepuitkomst.KOPPELING_ONVERWACHT,
            ProfielAanroep.duid(IllegalStateException("x"), viaOutway = false),
        )
    }

    private companion object {
        const val GRANT_HASH = "profiel-service.grant-hash"
        const val WACHTTIJD_MS = 50L

        fun handshake(oorzaak: Throwable) = SSLHandshakeException("Failed to create SSL connection").apply { initCause(oorzaak) }

        @JvmStatic
        fun verwerkingsfouten(): List<Arguments> = listOf(
            Arguments.of(JsonParseException(null, "x"), false, Aanroepuitkomst.DIENST_ONLEESBAAR),
            Arguments.of(SSLHandshakeException("x"), false, Aanroepuitkomst.KOPPELING_TLS_FOUT),
            Arguments.of(handshake(CertificateException("x")), true, Aanroepuitkomst.KOPPELING_TLS_FOUT),
            Arguments.of(handshake(CertificateException(ClosedChannelException())), true, Aanroepuitkomst.KOPPELING_TLS_FOUT),
            Arguments.of(
                IOException("javax.net.ssl.SSLHandshakeException: Received fatal alert: bad_certificate"),
                true,
                Aanroepuitkomst.KOPPELING_TLS_FOUT,
            ),
            Arguments.of(handshake(ClosedChannelException()), false, Aanroepuitkomst.DIENST_NETWERKFOUT),
            Arguments.of(handshake(ClosedChannelException()), true, Aanroepuitkomst.KOPPELING_NETWERKFOUT),
            Arguments.of(ClosedChannelException(), true, Aanroepuitkomst.DIENST_NETWERKFOUT),
            Arguments.of(NoRouteToHostException("x"), true, Aanroepuitkomst.KOPPELING_NETWERKFOUT),
            Arguments.of(SocketException("Network is unreachable: x"), true, Aanroepuitkomst.KOPPELING_NETWERKFOUT),
            Arguments.of(SocketException("Connection reset"), true, Aanroepuitkomst.DIENST_NETWERKFOUT),
            Arguments.of(ConnectException("x"), false, Aanroepuitkomst.DIENST_NETWERKFOUT),
            Arguments.of(ConnectException("x"), true, Aanroepuitkomst.KOPPELING_NETWERKFOUT),
            Arguments.of(UnknownHostException("x"), false, Aanroepuitkomst.DIENST_NETWERKFOUT),
            Arguments.of(UnknownHostException("x"), true, Aanroepuitkomst.KOPPELING_NETWERKFOUT),
            Arguments.of(TimeoutException("x"), true, Aanroepuitkomst.DIENST_TIMEOUT),
            Arguments.of(SocketTimeoutException("x"), false, Aanroepuitkomst.DIENST_TIMEOUT),
            Arguments.of(IOException("Connection was closed"), true, Aanroepuitkomst.DIENST_NETWERKFOUT),
        )
    }
}
