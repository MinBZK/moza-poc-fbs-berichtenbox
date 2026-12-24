package nl.rijksoverheid.moz.fbs.common.afhankelijkheid

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.TimeUnit

class AfhankelijkheidmetingTest {

    private val registry = SimpleMeterRegistry()

    @Test
    fun `registreren zet elke uitkomst op 0`() {
        Afhankelijkheidmeting.registreer("a", registry)

        val timers = registry.find(Afhankelijkheidmeting.METER).tag("afhankelijkheid", "a").timers()

        assertEquals(Aanroepuitkomst.entries.size, timers.size)
        assertEquals(0L, timers.sumOf { it.count() })
    }

    @Test
    fun `een aanroep telt alleen onder zijn eigen dienst en uitkomst, met zijn duur`() {
        Afhankelijkheidmeting.registreer("a", registry)
        Afhankelijkheidmeting.registreer("b", registry)

        Afhankelijkheidmeting.meet("a", Aanroepuitkomst.DIENST_TIMEOUT, Duration.ofMillis(250), registry)

        val geteld = registry.find(Afhankelijkheidmeting.METER).timers().single { it.count() > 0 }

        assertEquals("a", geteld.id.getTag("afhankelijkheid"))
        assertEquals("dienst", geteld.id.getTag("kant"))
        assertEquals("timeout", geteld.id.getTag("oorzaak"))
        assertEquals(250.0, geteld.totalTime(TimeUnit.MILLISECONDS))
    }

    @Test
    fun `een mislukte meting raakt de aanroeper niet`() {
        // Dezelfde naam en labels als ander type meter: de registry weigert de timer dan.
        Counter.builder(Afhankelijkheidmeting.METER)
            .tag("afhankelijkheid", "a").tag("kant", "geen").tag("oorzaak", "geen")
            .register(registry)

        assertDoesNotThrow { Afhankelijkheidmeting.meet("a", Aanroepuitkomst.GESLAAGD, Duration.ZERO, registry) }
    }
}
