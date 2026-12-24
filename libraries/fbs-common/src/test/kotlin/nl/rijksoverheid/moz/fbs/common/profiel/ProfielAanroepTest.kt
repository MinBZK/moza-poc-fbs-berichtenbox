package nl.rijksoverheid.moz.fbs.common.profiel

import com.fasterxml.jackson.core.JsonParseException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Aanroepuitkomst
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Afhankelijkheidmeting
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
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
        @JvmStatic
        fun verwerkingsfouten(): List<Arguments> = listOf(
            Arguments.of(JsonParseException(null, "x"), false, Aanroepuitkomst.DIENST_ONLEESBAAR),
            Arguments.of(SSLHandshakeException("x"), false, Aanroepuitkomst.KOPPELING_TLS_FOUT),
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
