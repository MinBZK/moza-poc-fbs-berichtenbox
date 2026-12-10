package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource

class MeldingtoegangTest {

    private val token = "melding-token-1"

    @ParameterizedTest
    @ValueSource(strings = ["Bearer melding-token-1", "bearer melding-token-1", "BEARER melding-token-1"])
    fun `het juiste token mag door`(header: String) {
        assertTrue(Meldingtoegang.toegestaan(token, header, "prod"))
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "Bearer", "Bearer ", "Bearer melding-token-2", "Bearer melding-token-", "Basic melding-token-1", "melding-token-1"])
    fun `al het andere wordt geweigerd`(header: String?) {
        assertFalse(Meldingtoegang.toegestaan(token, header, "prod"))
        assertFalse(Meldingtoegang.toegestaan(token, header, "dev"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    fun `zonder token is het pad in dev en test open`(profiel: String) {
        assertTrue(Meldingtoegang.toegestaan(null, null, profiel))
    }

    @ParameterizedTest
    @ValueSource(strings = ["prod", "acceptatie", "dev,demo", ""])
    fun `zonder token is het pad elders dicht`(profiel: String) {
        assertFalse(Meldingtoegang.toegestaan(null, "Bearer iets", profiel))
    }
}
