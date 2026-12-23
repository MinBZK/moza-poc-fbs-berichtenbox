package nl.rijksoverheid.moz.fbs.common

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource

class BeheerpoortTransportTest {

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    fun `in dev en test is er geen eis`(profiel: String) {
        assertFalse(BeheerpoortTransport.valideer(null, tlsIngesteld = false, profiel))
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", " ", "mesh", "APP", "nee"])
    fun `buiten dev en test is een ontbrekende of onbekende waarde een startfout`(instelling: String?) {
        assertThrows<IllegalStateException> { BeheerpoortTransport.valideer(instelling, tlsIngesteld = true, "prod") }
    }

    @Test
    fun `app vraagt TLS op de beheerpoort`() {
        assertThrows<IllegalStateException> { BeheerpoortTransport.valideer("app", tlsIngesteld = false, "prod") }
        assertFalse(BeheerpoortTransport.valideer("app", tlsIngesteld = true, "prod"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["prod", "staging", "dev,demo"])
    fun `het pod-netwerk vertrouwen mag, maar hoort in de log`(profiel: String) {
        assertTrue(BeheerpoortTransport.valideer(" podnetwerk\n", tlsIngesteld = false, profiel))
    }
}
