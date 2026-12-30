package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import com.fasterxml.jackson.core.JsonParseException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.quarkus.runtime.StartupEvent
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag.DoorstuurMeting.Uitkomst
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijninschrijving
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLHandshakeException

class DoorstuurMetingTest {

    private val registry = SimpleMeterRegistry()

    private val register = mockk<Magazijnregister>()

    private val meting = DoorstuurMeting(registry, register)

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3])
    fun `na de start staat elke reeks van elk magazijn klaar op 0`(aantal: Int) {
        val oins = (1..aantal).map { "0000000900000000000$it" }
        every { register.alle() } returns oins.map { Magazijninschrijving(Oin(it), URI("http://localhost"), "Magazijn $it") }

        meting.registreer(StartupEvent())

        val tellers = registry.find("fbs.magazijn.doorsturen").counters()

        assertEquals(
            oins.flatMap { oin -> Uitkomst.entries.map { oin to it.label } }.toSet(),
            tellers.map { it.id.getTag("magazijn") to it.id.getTag("uitkomst") }.toSet(),
        )
        assertEquals(0.0, tellers.sumOf { it.count() })
        assertEquals(oins.toSet(), registry.find("fbs.magazijn.doorsturen.duur").timers().map { it.id.getTag("magazijn") }.toSet())
    }

    @Test
    fun `elke aanroep telt één keer bij zijn eigen magazijn, met zijn duur`() {
        assertEquals("a", meting.meet("A") { "a" })
        meting.meet("A") { "b" }
        meting.meet("B", { Uitkomst.FOUTANTWOORD }) { "" }

        assertEquals(mapOf("A geslaagd" to 2.0, "B foutantwoord" to 1.0), geteld())
        assertEquals(mapOf("A" to 2L, "B" to 1L), duren())
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fouten")
    fun `een fout gaat ongewijzigd door en telt onder zijn soort`(
        @Suppress("UNUSED_PARAMETER") geval: String,
        fout: Throwable,
        verwacht: String,
    ) {
        assertSame(fout, assertThrows<Throwable> { meting.meet<Unit>("A") { throw fout } })

        assertEquals(mapOf("A $verwacht" to 1.0), geteld())
        assertEquals(mapOf("A" to 1L), duren())
    }

    @ParameterizedTest
    @CsvSource("200, geslaagd", "204, geslaagd", "302, foutantwoord", "400, geweigerd", "404, geweigerd", "499, geweigerd", "500, foutantwoord", "503, foutantwoord")
    fun `een kale status telt onder zijn soort`(status: Int, verwacht: String) {
        assertEquals(verwacht, DoorstuurMeting.uitkomstVan(status).label)
    }

    @Test
    fun `alleen de eerste uitkomst telt, en een al vastgelegde duur blijft staan`() {
        val doorsturing = meting.start("A")

        doorsturing.beantwoord()
        assertEquals(emptyMap<String, Double>(), geteld())

        doorsturing.klaar(Uitkomst.GESLAAGD)
        doorsturing.klaar(IOException("te laat"))

        assertEquals(mapOf("A geslaagd" to 1.0), geteld())
        assertEquals(mapOf("A" to 1L), duren())
    }

    private fun geteld(): Map<String, Double> = registry.find("fbs.magazijn.doorsturen").counters()
        .filter { it.count() > 0 }
        .associate { "${it.id.getTag("magazijn")} ${it.id.getTag("uitkomst")}" to it.count() }

    private fun duren(): Map<String, Long> =
        registry.find("fbs.magazijn.doorsturen.duur").timers().associate { it.id.getTag("magazijn").orEmpty() to it.count() }

    private companion object {
        @JvmStatic
        fun fouten(): List<Arguments> {
            // Een oorzaak die naar zichzelf terugwijst, mag de meting niet laten hangen.
            val kring = RuntimeException("a")
            kring.initCause(RuntimeException("b", kring))

            return listOf(
                Arguments.of("404", status(404), "geweigerd"),
                Arguments.of("500", status(500), "foutantwoord"),
                Arguments.of("302", status(302), "foutantwoord"),
                Arguments.of("onleesbare JSON onder een 200", WebApplicationException(JsonParseException(null, "x"), 200), "foutantwoord"),
                Arguments.of("onleesbare JSON", ProcessingException(JsonParseException(null, "x")), "foutantwoord"),
                Arguments.of("verkeerd mediatype", ProcessingException("geen reader"), "foutantwoord"),
                Arguments.of("read-timeout", ProcessingException(TimeoutException()), "timeout"),
                Arguments.of("socket-timeout", ProcessingException(SocketTimeoutException()), "timeout"),
                Arguments.of("connection geweigerd", ProcessingException(ConnectException()), "onbereikbaar"),
                Arguments.of("TLS-handshake", ProcessingException(SSLHandshakeException("x")), "onbereikbaar"),
                Arguments.of("afgebroken antwoord", BijlageOverdrachtAfgebroken(IOException("weg")), "onbereikbaar"),
                Arguments.of("eigen fout", IllegalStateException("bug"), "interne_fout"),
                Arguments.of("kring van oorzaken", kring, "interne_fout"),
            )
        }

        private fun status(status: Int) = WebApplicationException(Response.status(status).build())
    }
}
