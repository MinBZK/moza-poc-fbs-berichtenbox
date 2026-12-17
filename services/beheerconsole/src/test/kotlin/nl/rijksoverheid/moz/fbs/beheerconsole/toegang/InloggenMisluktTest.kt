package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class InloggenMisluktTest {

    @ParameterizedTest
    @CsvSource(
        "access_denied, access_denied",
        "temporarily_unavailable, temporarily_unavailable",
        "registration_not_supported, registration_not_supported",
        "'', onbekend",
        "Access_Denied, onbekend",
        "access_denied alice, onbekend",
        "access_denied%0A, onbekend",
        "eigen_woord, onbekend",
    )
    fun `alleen een bekende OAuth-foutcode komt door`(waarde: String, verwacht: String) {
        assertEquals(verwacht, InloggenMislukt.oauthFoutcode(waarde))
    }

    @Test
    fun `zonder foutcode staat er geen`() {
        assertEquals("geen", InloggenMislukt.oauthFoutcode(null))
    }
}
