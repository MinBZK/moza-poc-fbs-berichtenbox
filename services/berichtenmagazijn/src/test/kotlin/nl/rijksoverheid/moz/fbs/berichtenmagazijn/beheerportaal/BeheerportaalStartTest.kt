package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import io.mockk.every
import io.mockk.mockk
import io.quarkus.runtime.StartupEvent
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.eclipse.microprofile.config.Config
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.Optional

class BeheerportaalStartTest {

    private val token = "x".repeat(32)

    private fun start(
        token: String?,
        volgend: String? = null,
        tls: String? = null,
        profiel: String = "prod",
        ingesteld: Map<String, String> = emptyMap(),
    ) {
        val config = mockk<Config> {
            every { getOptionalValue(any(), String::class.java) } answers { Optional.ofNullable(ingesteld[firstArg()]) }
        }

        BeheerportaalStart(Optional.ofNullable(token), Optional.ofNullable(volgend), Optional.ofNullable(tls), profiel, config)
            .controleer(StartupEvent())
    }

    // Een bestaande opstelling zonder beheerportaal hoort zonder nieuwe instelling te blijven starten.
    @Test
    fun `zonder token start de dienst zonder eis aan het transport`() {
        assertDoesNotThrow { start(token = null) }
    }

    @Test
    fun `met een token, ook alleen het volgende, is het transport verplicht`() {
        assertThrows<IllegalStateException> { start(token) }
        assertThrows<IllegalStateException> { start(token = null, volgend = token) }
        assertDoesNotThrow { start(token, tls = "podnetwerk") }
        assertDoesNotThrow { start(token, profiel = "dev") }
    }

    private fun logVan(token: String?, tls: String? = null, ingesteld: Map<String, String> = emptyMap()): String = Logvanger().use { log ->
        start(token, tls = tls, ingesteld = ingesteld)
        log.tekst()
    }

    // Op deze namen hangt de alert-routing van de beheerder.
    @Test
    fun `de log noemt een open klep en een ontbrekend token, en anders niets`() {
        val zonderTls = logVan(token, tls = "podnetwerk")

        assertTrue(zonderTls.contains("BEHEERPOORT_ONVERSLEUTELD"), zonderTls)
        assertFalse(zonderTls.contains(token), "de waarde van het token hoort niet in de log")

        assertEquals("", logVan(token, tls = "app", ingesteld = mapOf("quarkus.management.tls-configuration-name" to "beheer")))

        val zonderToken = logVan(token = null)

        assertTrue(zonderToken.contains("BEHEERPORTAAL_ZONDER_TOKEN"), zonderToken)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "quarkus.management.tls-configuration-name",
            "quarkus.management.ssl.certificate.files",
            "quarkus.management.ssl.certificate.key-store-file",
        ],
    )
    fun `TLS op de beheerpoort is op elke manier van instellen herkend`(naam: String) {
        assertDoesNotThrow { start(token, tls = "app", ingesteld = mapOf(naam to "waarde")) }
        assertThrows<IllegalStateException> { start(token, tls = "app", ingesteld = mapOf(naam to " ")) }
    }
}
