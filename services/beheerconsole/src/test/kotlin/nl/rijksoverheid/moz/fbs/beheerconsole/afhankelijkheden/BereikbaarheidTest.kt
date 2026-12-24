package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afhankelijkheid
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afhankelijkheid.StandEnum
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Aanroepuitkomst
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Kant
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path
import kotlin.io.path.readText

class BereikbaarheidTest {

    private val bereikbaarheid = Bereikbaarheid(Bronlezer("Prometheus", "Afhankelijkheden", "het portaal"))

    private fun stand(vararg reeksen: Prometheusreeks): Afhankelijkheid = bereikbaarheid.van(reeksen.toList()).single()

    @ParameterizedTest
    @CsvSource(
        "0, 0, 0, GEEN_AANROEPEN,,",
        "5, 0, 0, BEREIKBAAR, 0,",
        "1, 9, 90, BEREIKBAAR, 99,",
        "999, 1, 0, BEREIKBAAR, 1,",
        "0.01, 500, 500, BEREIKBAAR, 99,",
        "0, 2, 1, STORING_BIJ_DIENST, 100, timeout",
        "0, 1, 2, FOUT_IN_KOPPELING, 100, tls_fout",
        "0, 2, 2, FOUT_IN_KOPPELING, 100, tls_fout",
        "0, 0.4, 0, STORING_BIJ_DIENST, 100, timeout",
    )
    fun `de stand volgt uit wat er lukte en welke kant het meest mislukte`(
        geen: String,
        dienst: String,
        koppeling: String,
        stand: StandEnum,
        percentage: Int?,
        oorzaak: String?,
    ) {
        val gelezen = stand(reeks("geen", "geen", geen), reeks("dienst", "timeout", dienst), reeks("koppeling", "tls_fout", koppeling))

        assertEquals(stand, gelezen.stand)

        val json = ObjectMapper().valueToTree<JsonNode>(gelezen)

        assertEquals(percentage, json["percentageMislukt"].takeIf { it.isNumber }?.intValue())
        assertEquals(oorzaak, json["oorzaak"].takeIf { it.isTextual }?.asText())
    }

    @Test
    fun `de oorzaak is de meest voorkomende van de kant die het bepaalt`() {
        val gelezen = stand(
            reeks("dienst", "timeout", "2"),
            reeks("dienst", "http_fout", "3"),
            reeks("koppeling", "tls_fout", "4"),
        )

        assertEquals(StandEnum.STORING_BIJ_DIENST, gelezen.stand)
        assertEquals("http_fout", gelezen.oorzaak)
    }

    @Test
    fun `zonder reeksen is er geen dienst, en meer diensten staan los van elkaar op naam`() {
        assertEquals(emptyList<Afhankelijkheid>(), bereikbaarheid.van(emptyList()))

        val gelezen = bereikbaarheid.van(
            listOf(reeks("dienst", "timeout", "3", "profielservice"), reeks("geen", "geen", "3", "aanmeld"), reeks("geen", "geen", "0", "profielservice")),
        )

        assertEquals(
            listOf("aanmeld" to StandEnum.BEREIKBAAR, "profielservice" to StandEnum.STORING_BIJ_DIENST),
            gelezen.map { it.naam to it.stand },
        )
    }

    // Het magazijn kiest de labels uit deze lijst; een oorzaak zonder tekst toont het scherm als code.
    @Test
    fun `het scherm heeft een tekst voor elke oorzaak die een dienst kan meten`() {
        val scherm = Path.of("src/main/webui/src/onderdelen/afhankelijkheden/AfhankelijkhedenPagina.tsx").readText()
        val oorzaken = Aanroepuitkomst.entries.filter { it.kant != Kant.GEEN }.map { it.oorzaak }.toSet()

        assertEquals(emptyList<String>(), oorzaken.filterNot { "\n  $it: \"" in scherm })
    }

    @ParameterizedTest
    @MethodSource("onvolledig")
    fun `een reeks die niet klopt is een fout van de bron, en geen stand`(reeks: Prometheusreeks?) {
        val fout = assertThrows<FbsFoutException> { bereikbaarheid.van(listOf(reeks("geen", "geen", "3"), reeks)) }

        assertEquals(Foutcode.KETEN_FOUT, fout.foutcode)
    }

    companion object {
        private fun reeks(kant: String, oorzaak: String, aantal: String, dienst: String = "aanmeld") =
            Prometheusreeks(mapOf("afhankelijkheid" to dienst, "kant" to kant, "oorzaak" to oorzaak), listOf("1766570400.1", aantal))

        @JvmStatic
        fun onvolledig(): List<Prometheusreeks?> {
            val goed = reeks("geen", "geen", "3")

            return listOf(
                null,
                goed.copy(metric = null),
                goed.copy(value = null),
                goed.copy(value = listOf("1766570400.1")),
                reeks("geen", "geen", "NaN"),
                reeks("geen", "geen", "+Inf"),
                reeks("geen", "geen", "-1"),
                reeks("geen", "geen", "veel"),
                reeks("nieuw", "geen", "3"),
            ) + listOf("afhankelijkheid", "kant", "oorzaak").map { goed.copy(metric = goed.metric!! - it) }
        }
    }
}
