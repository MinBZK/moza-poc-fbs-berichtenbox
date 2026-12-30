package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class LogboekMetingTest {

    private val registry = SimpleMeterRegistry()

    private fun geweigerd() = registry.find("fbs.logboek.geweigerd").counter()?.count() ?: 0.0

    private val afwijkingen = mockk<Logboekafwijkingen>(relaxed = true)

    // Een lezend verzoek krijgt een 500 in plaats van de gegevens: er is niets verstrekt.
    @ParameterizedTest
    @ValueSource(strings = ["GET", "HEAD", "OPTIONS"])
    fun `een lezend verzoek dat het logboek tegenhield, is geweigerd`(methode: String) {
        LogboekMeting.schrijffout(methode, "/api/v1/berichten", afwijkingen, registry)

        assertEquals(1.0, geweigerd())
        verify(exactly = 0) { afwijkingen.meld(any(), any()) }
    }

    // De aanlevering schrijft het logboek vóór de opslag: een schrijffout betekent dat er niets is opgeslagen.
    @Test
    fun `een aanlevering die het logboek tegenhield, is geweigerd`() {
        LogboekMeting.schrijffout("POST", "/api/v1/aanleveringen", afwijkingen, registry)

        assertEquals(1.0, geweigerd())
        verify(exactly = 0) { afwijkingen.meld(any(), any()) }
    }

    // De wrapper schrijft pas ná de methode: de wijziging staat, de logregel ontbreekt.
    @Test
    fun `een wijzigend verzoek is doorgevoerd zonder logregel`() {
        LogboekMeting.schrijffout("DELETE", "/api/v1/berichten/5f0c3e4a-0000-4000-8000-000000000001", afwijkingen, registry)

        assertEquals(0.0, geweigerd())
        verify(exactly = 1) {
            afwijkingen.meld(LogboekMeting.Waarschuwing.ZONDER_LOGREGEL, "DELETE /api/v1/berichten/5f0c3e4a-0000-4000-8000-000000000001")
        }
    }
}
