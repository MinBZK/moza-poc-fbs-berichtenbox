package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import io.netty.handler.codec.PrematureChannelClosureException
import io.vertx.core.http.HttpClosedException
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import nl.rijksoverheid.moz.fbs.testhulp.ongeldigeHttp
import org.jboss.logging.Logger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

/**
 * Pint de allowlist-invariant van [isUpstreamStoring]/[mapUpstreamFout]: alleen
 * een echte 4xx propageert 1-op-1; transport-fouten en elke non-4xx worden 502.
 */
class UpstreamFaultTest {

    private val log: Logger = Logger.getLogger(UpstreamFaultTest::class.java)

    @Test
    fun `een echte 4xx is geen upstream-storing en propageert`() {
        assertFalse(isUpstreamStoring(WebApplicationException("niet gevonden", 404)))

        val ex = assertThrows<WebApplicationException> {
            mapUpstreamFout(log, "test") { throw WebApplicationException("conflict", 409) }
        }

        assertEquals(409, ex.response.status)
    }

    @Test
    fun `een 5xx is een upstream-storing en wordt 502`() {
        assertTrue(isUpstreamStoring(WebApplicationException("down", 503)))

        val ex = assertThrows<WebApplicationException> {
            mapUpstreamFout(log, "test") { throw WebApplicationException("down", 503) }
        }

        assertEquals(502, ex.response.status)
    }

    @Test
    fun `een WAE zonder response telt als transport-storing en wordt 502`() {
        val zonderResponse = io.mockk.mockk<WebApplicationException>(relaxed = true) {
            io.mockk.every { response } returns null
        }

        assertTrue(isUpstreamStoring(zonderResponse))
    }

    @Test
    fun `een ProcessingException wordt 502`() {
        val ex = assertThrows<WebApplicationException> {
            mapUpstreamFout(log, "test") { throw ProcessingException("connect timeout") }
        }

        assertEquals(502, ex.response.status)
    }

    @ParameterizedTest
    @MethodSource("transportfouten")
    fun `een transportfout wordt 502, met één error-regel zonder de melding`(fout: RuntimeException) {
        val (ex, regels, log) = Logvanger().use { vanger ->
            val ex = assertThrows<WebApplicationException> { mapUpstreamFout(log, "test") { throw fout } }

            Triple(ex, vanger.regels(), vanger.tekst())
        }

        assertEquals(502, ex.response.status)
        assertEquals(listOf("SEVERE"), regels.map { it.level.name.replace("ERROR", "SEVERE") })
        assertTrue("upstream transport-fout" in log, log)
        assertTrue(fout.javaClass.name in log, log)
        herkenbareDelen("999993653").forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
    }

    @Test
    fun `een eigen fout blijft een eigen fout`() {
        assertThrows<IllegalStateException> { mapUpstreamFout(log, "test") { throw IllegalStateException("bug") } }
    }

    @Test
    fun `een onverwachte non-4xx-status (3xx) telt als storing`() {
        assertTrue(isUpstreamStoring(WebApplicationException("redirect?", 302)))
    }

    companion object {

        @JvmStatic
        fun transportfouten() = listOf(
            ProcessingException("antwoord voor 999993653", IllegalStateException("999993653")),
            HttpClosedException("999993653"),
            PrematureChannelClosureException("999993653"),
            ongeldigeHttp(),
        )
    }
}
