package nl.rijksoverheid.moz.fbs.common.fsc

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource

class FscFoutcodeTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "  "])
    fun `zonder waarde is er geen foutcode`(waarde: String?) {
        assertNull(FscFoutcode.van(waarde))
    }

    @Test
    fun `een gewone code komt terug zonder witruimte eromheen`() {
        assertEquals("ERROR_CODE_SERVICE_UNREACHABLE", FscFoutcode.van(" ERROR_CODE_SERVICE_UNREACHABLE "))
    }

    // De code gaat de log in; alles met een andere vorm kan een naam, nummer of nagemaakte logregel zijn.
    @ParameterizedTest
    @ValueSource(strings = ["999993653", "BSN999993653", "Jan de Vries", "FOUT\nERROR nagemaakt", "fout"])
    fun `een andere vorm wordt vervangen`(waarde: String) {
        assertEquals(FscFoutcode.ONLEESBAAR, FscFoutcode.van(waarde))
    }

    @Test
    fun `een code van meer dan tachtig tekens wordt vervangen`() {
        assertEquals("A".repeat(80), FscFoutcode.van("A".repeat(80)))
        assertEquals(FscFoutcode.ONLEESBAAR, FscFoutcode.van("A".repeat(81)))
    }
}
