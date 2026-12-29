package nl.rijksoverheid.moz.fbs.beheerconsole.wissen

import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.Prometheusreeks
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Wisoverzicht
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Wisoverzicht.StandEnum
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant

class WisstandTest {

    private val nu = Instant.parse("2026-06-10T12:00:00Z")

    private fun reeks(meting: String, waarde: String, soort: String? = null) =
        Prometheusreeks(listOfNotNull("meting" to meting, soort?.let { "soort" to it }).toMap(), listOf("1", waarde))

    private fun reeksen(
        rondeUurGeleden: Double? = 9.0,
        geslaagdUurGeleden: Double? = rondeUurGeleden,
        achterstand: String = "0",
        bestond: Boolean = true,
    ): List<Prometheusreeks> {
        fun sinds1970(urenGeleden: Double?) = urenGeleden?.let { (nu.epochSecond - it * 3600).toString() } ?: "0"

        return listOfNotNull(
            reeks("ronde", sinds1970(rondeUurGeleden)),
            reeks("geslaagd", sinds1970(geslaagdUurGeleden)),
            reeks("gemeten", "1"),
            reeks("wachtend", "3"),
            reeks("achterstand", achterstand),
            reeks("gewist", "41.6"),
            reeks("fouten", "0", "wissen"),
            reeks("bestond", "5").takeIf { bestond },
        )
    }

    private fun vul(reeksen: List<Prometheusreeks?>): Wisoverzicht =
        Wisstand(Bronlezer("Prometheus", "Wissen", "het portaal"), nu)
            .vul(Wisoverzicht(true, "test", Links(Link("/api/v1/wissen"))), reeksen)

    @ParameterizedTest
    @CsvSource(
        "9, 9, 0, true, LOOPT",
        "9, 9, 172800, true, LOOPT",
        "9, 9, 172801, true, LOOPT_ACHTER",
        "36, 36, 0, true, LOOPT",
        "36.01, 36.01, 0, true, STAAT_STIL",
        "9, 33, 0, true, FOUTEN",
        "9, , 0, true, FOUTEN",
        "9, 33, 172801, true, LOOPT_ACHTER",
        "40, 60, 0, true, STAAT_STIL",
        ", , 172801, false, LOOPT_ACHTER",
        "40, 40, 172801, true, STAAT_STIL",
        ", , 172801, true, STAAT_STIL",
        ", , 0, true, STAAT_STIL",
        ", , 0, false, NOG_GEEN_RONDE",
        "1, 1, 0, false, LOOPT",
    )
    fun `de stand volgt de grenzen van de meldingen`(ronde: Double?, geslaagd: Double?, achterstand: String, bestond: Boolean, stand: StandEnum) {
        assertEquals(stand, vul(reeksen(ronde, geslaagd, achterstand, bestond)).stand)
    }

    @Test
    fun `de cijfers komen mee, afgerond op hele berichten`() {
        val overzicht = vul(reeksen(9.0, 33.0, "7200.4"))

        assertEquals(Instant.parse("2026-06-10T03:00:00Z"), overzicht.laatsteRondeOp)
        assertEquals(Instant.parse("2026-06-09T03:00:00Z"), overzicht.laatsteGeslaagdeRondeOp)
        assertEquals(3L, overzicht.aantalWachtend)
        assertEquals(7200L, overzicht.achterstandSeconden)
        assertEquals(42L, overzicht.aantalGewist)
        assertEquals(emptyList<Any>(), overzicht.fouten)
    }

    @Test
    fun `zonder ronde ontbreken de tijdstippen`() {
        val overzicht = vul(reeksen(null, null))

        assertNull(overzicht.laatsteRondeOp)
        assertNull(overzicht.laatsteGeslaagdeRondeOp)
    }

    @Test
    fun `een afgebroken eerste ronde telt als fout, en gaat na een stilstand niet voor`() {
        val fout = reeks("fouten", "1", "ronde")

        assertEquals(StandEnum.FOUTEN, vul(reeksen(null, null, bestond = false) + fout).stand)
        assertEquals(StandEnum.STAAT_STIL, vul(reeksen(null, null) + fout).stand)
    }

    // Het magazijn zet elke soort vanaf de start op 0, dus geen enkele reeks is niet hetzelfde als geen fouten.
    @Test
    fun `zonder een enkele foutenreeks volgt een fout`() {
        assertThrows<FbsFoutException> { vul(reeksen().filterNot { it.metric?.get("meting") == "fouten" }) }
    }

    @Test
    fun `fouten staan per soort, op naam, en een halve telt als een hele`() {
        val overzicht = vul(reeksen().filterNot { it.metric?.get("meting") == "fouten" } + reeks("fouten", "2.1", "wissen") + reeks("fouten", "0", "ronde") + reeks("fouten", "0.4", "logboek"))

        assertEquals(StandEnum.FOUTEN, overzicht.stand)
        assertEquals(listOf("logboek" to 1, "wissen" to 2), overzicht.fouten.map { it.soort to it.aantal })
    }

    // Oude cijfers van een magazijn dat weg is, mogen niet lezen als "het wissen loopt".
    @Test
    fun `zonder verse meting is er geen stand uit oude cijfers`() {
        val overzicht = vul(reeksen().filterNot { it.metric?.get("meting") == "gemeten" })

        assertEquals(StandEnum.GEEN_MEETGEGEVENS, overzicht.stand)
        assertNull(overzicht.laatsteRondeOp)
        assertEquals(StandEnum.GEEN_MEETGEGEVENS, vul(emptyList()).stand)
    }

    @ParameterizedTest
    @ValueSource(strings = ["ronde", "geslaagd", "wachtend", "achterstand", "gewist"])
    fun `ontbreekt een cijfer, is het onleesbaar of staat het er dubbel, dan volgt een fout`(meting: String) {
        val heel = reeksen()

        listOf(
            heel.filterNot { it.metric?.get("meting") == meting },
            heel.map { if (it.metric?.get("meting") == meting) reeks(meting, "NaN") else it },
            heel + reeks(meting, "1"),
            heel + null,
            heel + Prometheusreeks(null, listOf("1", "1")),
        ).forEach { reeksen -> assertThrows<FbsFoutException> { vul(reeksen) } }
    }

    @Test
    fun `een fout zonder soort of getal is geen antwoord`() {
        assertThrows<FbsFoutException> { vul(reeksen() + reeks("fouten", "1")) }
        assertThrows<FbsFoutException> { vul(reeksen() + reeks("fouten", "NaN", "wissen")) }
    }
}
