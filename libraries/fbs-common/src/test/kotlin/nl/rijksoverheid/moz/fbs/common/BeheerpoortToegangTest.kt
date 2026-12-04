package nl.rijksoverheid.moz.fbs.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource

class BeheerpoortToegangTest {

    private val token = "s3cr3t-token"

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    fun `zonder token is de poort in dev en test open`(profiel: String) {
        assertTrue(BeheerpoortToegang.toegestaan(listOf(null), null, profiel))
        assertTrue(BeheerpoortToegang.toegestaan(listOf(""), "Bearer iets", profiel))
    }

    // Een vergeten geheim mag geen open endpoint opleveren; ook een samengesteld profiel niet.
    @ParameterizedTest
    @ValueSource(strings = ["prod", "staging", "acceptatie", "dev,demo", "DEV", ""])
    fun `zonder token is de poort buiten dev en test dicht`(profiel: String) {
        assertFalse(BeheerpoortToegang.toegestaan(listOf(null), null, profiel))
        assertFalse(BeheerpoortToegang.toegestaan(listOf("  "), "Bearer   ", profiel))
        assertFalse(BeheerpoortToegang.toegestaan(listOf(null), "Bearer $token", profiel))
    }

    @ParameterizedTest
    @ValueSource(strings = ["Bearer s3cr3t-token", "bearer s3cr3t-token", "BEARER s3cr3t-token"])
    fun `het juiste token mag door, het schema is hoofdletterongevoelig`(header: String) {
        assertTrue(BeheerpoortToegang.toegestaan(listOf(token), header, "prod"))
    }

    // Mét token geldt de eis ook lokaal: anders test een lokale opstelling met token niets.
    @ParameterizedTest
    @ValueSource(strings = ["dev", "test", "prod"])
    fun `met token geldt de eis in elk profiel`(profiel: String) {
        assertFalse(BeheerpoortToegang.toegestaan(listOf(token), null, profiel))
        assertTrue(BeheerpoortToegang.toegestaan(listOf(token), "Bearer $token", profiel))
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
        strings = [
            "",
            "Bearer",
            "Bearer ",
            "Bearer  s3cr3t-token",
            "Bearer s3cr3t-token ",
            "Bearer s3cr3t-tokem",
            "Bearer s3cr3t-toke",
            "Bearer s3cr3t-token2",
            "Bearer S3CR3T-TOKEN",
            "Basic czNjcjN0LXRva2Vu",
            "s3cr3t-token",
            "Bearers3cr3t-token",
            "Token s3cr3t-token",
        ],
    )
    fun `elk ander token of een andere header wordt geweigerd`(header: String?) {
        assertFalse(BeheerpoortToegang.toegestaan(listOf(token), header, "prod"))
    }

    // Een geheim dat met `echo` zonder `-n` is gemaakt, eindigt op een newline; de scraper stuurt hem zonder.
    @ParameterizedTest
    @ValueSource(strings = ["s3cr3t-token\n", " s3cr3t-token ", "\ts3cr3t-token\r\n"])
    fun `witruimte om het geconfigureerde token telt niet mee`(geconfigureerd: String) {
        assertTrue(BeheerpoortToegang.toegestaan(listOf(geconfigureerd), "Bearer $token", "prod"))
        assertEquals(listOf(token), BeheerpoortToegang.ingesteld(listOf(geconfigureerd)))
    }

    // Een token van alleen witruimte is geen token: dicht buiten dev/test, en dan hoort de startwaarschuwing erbij.
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", " ", "\n", " \t "])
    fun `een leeg token is geen token`(geconfigureerd: String?) {
        assertTrue(BeheerpoortToegang.ingesteld(listOf(geconfigureerd)).isEmpty())
        assertTrue(BeheerpoortToegang.dichtZonderToken(listOf(geconfigureerd), "prod"))
        assertFalse(BeheerpoortToegang.dichtZonderToken(listOf(geconfigureerd), "test"))
        assertFalse(BeheerpoortToegang.toegestaan(listOf(geconfigureerd), "Bearer  ", "prod"))
    }

    @Test
    fun `met een token is de poort nooit dicht zonder token`() {
        assertFalse(BeheerpoortToegang.dichtZonderToken(listOf(token), "prod"))
    }

    // --- twee tokens: dat van het platform en een eigen ---------------------------------------------

    private val tweede = "eigen-prometheus"

    @ParameterizedTest
    @ValueSource(strings = ["s3cr3t-token", "eigen-prometheus"])
    fun `met twee tokens geeft elk van de twee toegang`(aangeboden: String) {
        assertTrue(BeheerpoortToegang.toegestaan(listOf(token, tweede), "Bearer $aangeboden", "prod"))
        assertTrue(BeheerpoortToegang.toegestaan(listOf(tweede, token), "Bearer $aangeboden", "prod"))
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "Bearer ", "Bearer eigen-prometheus2", "Bearer s3cr3t-tokeneigen-prometheus", "Bearer andere"])
    fun `met twee tokens wordt al het andere geweigerd`(header: String?) {
        assertFalse(BeheerpoortToegang.toegestaan(listOf(token, tweede), header, "prod"))
    }

    // Alleen het eigen token gezet (geen metrics-scraper): de poort is open voor dat token, en niet dicht.
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "  "])
    fun `een ontbrekend token naast een ingesteld token telt niet`(leeg: String?) {
        val tokens = listOf(leeg, tweede)

        assertEquals(listOf(tweede), BeheerpoortToegang.ingesteld(tokens))
        assertFalse(BeheerpoortToegang.dichtZonderToken(tokens, "prod"))
        assertTrue(BeheerpoortToegang.toegestaan(tokens, "Bearer $tweede", "prod"))
        assertFalse(BeheerpoortToegang.toegestaan(tokens, "Bearer  ", "prod"))
        assertFalse(BeheerpoortToegang.toegestaan(tokens, null, "dev"))
    }

    @Test
    fun `hetzelfde token twee keer is één token`() {
        assertEquals(listOf(token), BeheerpoortToegang.ingesteld(listOf(token, " $token\n")))
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "prod"])
    fun `zonder enig token gelden de regels van een ontbrekend token`(profiel: String) {
        assertEquals(profiel == "dev", BeheerpoortToegang.toegestaan(emptyList(), null, profiel))
        assertEquals(profiel == "prod", BeheerpoortToegang.dichtZonderToken(emptyList(), profiel))
        assertEquals(profiel == "prod", BeheerpoortToegang.dichtZonderToken(listOf(null, " "), profiel))
    }

    // --- welk token, en de minimale lengte van een eigen token --------------------------------------

    @Test
    fun `welk noemt het token dat paste, en niets bij geen`() {
        val geheimen = listOf(token, tweede)

        assertEquals(0, BeheerpoortToegang.welk(geheimen, "Bearer $token"))
        assertEquals(1, BeheerpoortToegang.welk(geheimen, "bearer $tweede"))
        assertEquals(null, BeheerpoortToegang.welk(geheimen, "Bearer andere"))
        assertEquals(null, BeheerpoortToegang.welk(geheimen, null))
        assertEquals(null, BeheerpoortToegang.welk(emptyList(), "Bearer $token"))
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 31])
    fun `een eigen token korter dan de grens is buiten dev en test te kort`(lengte: Int) {
        val kort = "x".repeat(lengte)

        assertTrue(BeheerpoortToegang.teKort(kort, "prod"))
        assertTrue(BeheerpoortToegang.teKort(" $kort\n", "dev,demo"))
        assertFalse(BeheerpoortToegang.teKort(kort, "dev"))
        assertFalse(BeheerpoortToegang.teKort(kort, "test"))
    }

    @ParameterizedTest
    @ValueSource(ints = [32, 64])
    fun `een eigen token vanaf de grens is lang genoeg`(lengte: Int) {
        assertFalse(BeheerpoortToegang.teKort("x".repeat(lengte), "prod"))
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "  "])
    fun `geen eigen token is niet te kort`(leeg: String?) {
        assertFalse(BeheerpoortToegang.teKort(leeg, "prod"))
    }
}
