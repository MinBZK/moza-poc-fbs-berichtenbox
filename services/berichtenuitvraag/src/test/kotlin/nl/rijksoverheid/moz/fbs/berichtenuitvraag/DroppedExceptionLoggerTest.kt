package nl.rijksoverheid.moz.fbs.berichtenuitvraag

import com.fasterxml.jackson.core.JsonParseException
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.smallrye.mutiny.Uni
import io.smallrye.mutiny.infrastructure.Infrastructure
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag.MockSessiecacheProfile
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.util.concurrent.CountDownLatch

@QuarkusTest
@TestProfile(MockSessiecacheProfile::class)
class DroppedExceptionLoggerTest {

    /** Dezelfde keten als de bevraging van een magazijn, met een antwoord dat pas na de timeout komt. */
    @Test
    fun `een onleesbaar antwoord na de timeout komt zonder zijn melding in de log`() {
        val teLaat = CountDownLatch(1)

        val log = Logvanger().use { vanger ->
            assertThrows<io.smallrye.mutiny.TimeoutException> {
                Uni.createFrom().item<String> {
                    teLaat.await()

                    throw IllegalStateException("antwoord", JsonParseException(null, "Aanslag voor 999993653"))
                }
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .ifNoItem().after(Duration.ofMillis(50)).fail()
                    .await().indefinitely()
            }

            teLaat.countDown()
            await().atMost(Duration.ofSeconds(5)).until { "niemand meer op het resultaat wachtte" in vanger.tekst() }

            vanger.tekst()
        }

        assertTrue(JsonParseException::class.java.name in log, log)
        (herkenbareDelen("999993653") + "Aanslag").forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
    }
}
