package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LogboekMetingTest {

    private val registry = SimpleMeterRegistry()

    private fun geweigerd() = registry.find("fbs.logboek.geweigerd").counter()?.count() ?: 0.0

    private val afwijkingen = mockk<Logboekafwijkingen>(relaxed = true)

    @Test
    fun `een verzoek dat niets doorvoerde, is geweigerd`() {
        LogboekMeting.schrijffout(null, afwijkingen, registry)

        assertEquals(1.0, geweigerd())
        verify(exactly = 0) { afwijkingen.meld(any(), any()) }
    }

    @Test
    fun `een doorgevoerde wijziging mist haar logregel, en telt niet als geweigerd`() {
        LogboekMeting.schrijffout("verwijderen berichtId=5f0c3e4a-0000-4000-8000-000000000001", afwijkingen, registry)

        assertEquals(0.0, geweigerd())

        verify(exactly = 1) {
            afwijkingen.meld(LogboekMeting.Waarschuwing.ZONDER_LOGREGEL, "verwijderen berichtId=5f0c3e4a-0000-4000-8000-000000000001")
        }
    }
}
