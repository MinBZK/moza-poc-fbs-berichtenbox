package nl.rijksoverheid.moz.fbs.berichtenuitvraag

import com.fasterxml.jackson.core.JsonParseException
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.smallrye.mutiny.CompositeException
import io.smallrye.mutiny.Uni
import io.smallrye.mutiny.infrastructure.Infrastructure
import io.vertx.core.http.HttpClosedException
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import java.util.concurrent.TimeoutException
import java.util.logging.Level
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag.MockSessiecacheProfile
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import nl.rijksoverheid.moz.fbs.testhulp.ongeldigeHttp
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.SocketException
import java.time.Duration
import java.util.concurrent.CountDownLatch

@QuarkusTest
@TestProfile(MockSessiecacheProfile::class)
class DroppedExceptionLoggerTest {

    /** Dezelfde keten als de bevraging van een magazijn, met een antwoord dat pas na de timeout komt. */
    @Test
    fun `een onleesbaar antwoord na de timeout komt zonder zijn melding in de log`() {
        val (niveau, log) = logVanTeLateFout(IllegalStateException("antwoord", JsonParseException(null, "Aanslag voor 999993653")))

        assertTrue(niveau.intValue() >= Level.SEVERE.intValue(), "$niveau")
        assertTrue(JsonParseException::class.java.name in log, log)
        (herkenbareDelen("999993653") + "Aanslag").forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
    }

    @Test
    fun `een storing elders die na de timeout binnenkomt is geen eigen fout`() {
        listOf(
            HttpClosedException("weg"),
            ProcessingException(TimeoutException("traag")),
            ProcessingException(SocketException("reset")),
            ProcessingException("ander mediatype"),
            WebApplicationException(500),
            WebApplicationException(599),
            CompositeException(HttpClosedException("weg"), SocketException("reset")),
            ongeldigeHttp(),
        ).forEach { fout ->
            val (niveau, log) = logVanTeLateFout(fout)

            assertTrue(niveau.intValue() in Level.INFO.intValue() + 1 until Level.SEVERE.intValue(), "$niveau: $log")
        }
    }

    @Test
    fun `een eigen fout of een 4xx na de timeout blijft een fout`() {
        listOf(
            IllegalStateException("bug"),
            ProcessingException(IllegalStateException("bug")),
            WebApplicationException(499),
            CompositeException(HttpClosedException("weg"), IllegalStateException("bug in de handler")),
        ).forEach { fout ->
            val (niveau, log) = logVanTeLateFout(fout)

            assertTrue(niveau.intValue() >= Level.SEVERE.intValue(), "$niveau: $log")
        }
    }

    private fun logVanTeLateFout(fout: Exception): Pair<Level, String> {
        val teLaat = CountDownLatch(1)

        return Logvanger().use { vanger ->
            assertThrows<io.smallrye.mutiny.TimeoutException> {
                Uni.createFrom().item<String> {
                    teLaat.await()

                    throw fout
                }
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .ifNoItem().after(Duration.ofMillis(50)).fail()
                    .await().indefinitely()
            }

            teLaat.countDown()
            await().atMost(Duration.ofSeconds(5)).until { "niemand meer op het resultaat wachtte" in vanger.tekst() }

            vanger.regels().single { it.message.orEmpty().contains("niemand meer") }.level to vanger.tekst()
        }
    }
}
