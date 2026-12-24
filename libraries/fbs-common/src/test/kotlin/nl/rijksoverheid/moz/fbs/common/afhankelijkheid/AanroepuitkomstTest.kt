package nl.rijksoverheid.moz.fbs.common.afhankelijkheid

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class AanroepuitkomstTest {

    @ParameterizedTest
    @CsvSource(
        // Het antwoord kwam van de dienst zelf.
        "500, , DIENST_HTTP_FOUT",
        "503, , DIENST_HTTP_FOUT",
        "408, , DIENST_HTTP_FOUT",
        "429, , DIENST_HTTP_FOUT",
        "200, , DIENST_ONLEESBAAR",
        "302, , KOPPELING_HTTP_FOUT",
        "400, , KOPPELING_HTTP_FOUT",
        "401, , KOPPELING_HTTP_FOUT",
        "404, , KOPPELING_HTTP_FOUT",
        "499, , KOPPELING_HTTP_FOUT",
        // Het antwoord kwam van een inway of outway; de status zegt dan niets.
        "400, UNKNOWN_GRANT_HASH_IN_HEADER, KOPPELING_FSC_FOUT",
        "500, UNABLE_TO_GET_TOKEN_FOR_GRANT_HASH, KOPPELING_FSC_FOUT",
        "404, ERROR_CODE_SERVICE_NOT_FOUND, DIENST_FSC_FOUT",
        "500, ONLEESBARE_FSC_FOUTCODE, KOPPELING_FSC_FOUT",
        "502, ERROR_CODE_SERVICE_UNREACHABLE, DIENST_FSC_FOUT",
        "500, ERROR_EXECUTING_PLUGIN_CHAIN, DIENST_FSC_FOUT",
        "503, COULD_NOT_SETUP_CONN_TO_INWAY, DIENST_FSC_FOUT",
    )
    fun `status en FSC-foutcode bepalen aan welke kant het ligt`(
        status: Int,
        fscFoutcode: String?,
        verwacht: Aanroepuitkomst,
    ) {
        assertEquals(verwacht, Aanroepuitkomst.vanStatus(status, fscFoutcode))
    }

    // Twee uitkomsten met dezelfde labels zouden in één reeks vallen.
    @Test
    fun `elke uitkomst heeft eigen labels`() {
        val labels = Aanroepuitkomst.entries.map { it.kant to it.oorzaak }

        assertEquals(labels.size, labels.toSet().size)
    }
}
