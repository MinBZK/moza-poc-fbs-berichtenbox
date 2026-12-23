package nl.rijksoverheid.moz.fbs.beheerconsole.stelsel

import io.quarkus.runtime.StartupEvent
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.Optional

class StelselregisterAdresTest {

    @Suppress("LongParameterList")
    private fun controle(
        profiel: String,
        url: String? = "https://stelselregister.example",
        root: String? = null,
        zonderRoot: Boolean = false,
        uitgever: String? = Testketen.OIN,
        omgeving: String? = Testketen.OMGEVING,
        eis: Stelselregistereis = StelselportaalEis(),
    ) =
        StelselregisterAdres(
            profiel,
            Optional.ofNullable(url),
            object : StelseldocumentConfig {
                override fun root(): Optional<String> = Optional.ofNullable(root)
                override fun uitgever(): Optional<String> = Optional.ofNullable(uitgever)
                override fun omgeving(): Optional<String> = Optional.ofNullable(omgeving)
                override fun unsafeZonderRoot(): Boolean = zonderRoot
            },
            eis,
        )

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test", "prod"])
    fun `zonder stelselregister start het stelselportaal niet`(profiel: String) {
        listOf(null, "", " ").forEach { url ->
            assertThrows<IllegalArgumentException> { controle(profiel, url = url, root = "pem").controleer(StartupEvent()) }
        }
    }

    @Test
    fun `zonder stelselregister start het magazijnportaal wel, en meldt het dat`() {
        listOf(null, "", " ").forEach { url ->
            val adres = controle("prod", url = url, uitgever = null, omgeving = null, eis = MagazijnportaalEis())

            val regel = Logvanger().use { vanger ->
                adres.controleer(StartupEvent())
                vanger.regels().single { "STELSELREGISTER_NIET_INGERICHT" in "${it.message} ${it.parameters?.joinToString()}" }
            }

            assertFalse(adres.ingericht)
            // Lager dan WARN ziet beheer hem niet.
            assertEquals("WARN", regel.level.name)
        }
    }

    // Met een adres gelden voor het magazijnportaal dezelfde eisen als voor het stelselportaal.
    @Test
    fun `met een stelselregister zijn uitgever, omgeving, https en root in elk portaal verplicht`() {
        listOf(StelselportaalEis(), MagazijnportaalEis()).forEach { eis ->
            assertThrows<IllegalArgumentException> { controle("dev", uitgever = null, eis = eis).controleer(StartupEvent()) }
            assertThrows<IllegalArgumentException> { controle("dev", omgeving = " ", eis = eis).controleer(StartupEvent()) }
            assertThrows<IllegalArgumentException> { controle("prod", eis = eis).controleer(StartupEvent()) }
            assertThrows<IllegalArgumentException> { controle("prod", url = "http://a", root = "pem", eis = eis).controleer(StartupEvent()) }
            assertDoesNotThrow { controle("prod", root = "pem", eis = eis).controleer(StartupEvent()) }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["prod", "acceptatie"])
    fun `buiten dev en test weigert de start zonder root`(profiel: String) {
        assertThrows<IllegalArgumentException> { controle(profiel).controleer(StartupEvent()) }
    }

    @Test
    fun `zonder root mag alleen bewust`() {
        assertDoesNotThrow { controle("prod", zonderRoot = true).controleer(StartupEvent()) }
    }

    // Ops hangt een alert-regel aan dit token; de waarde wijzigt niet zonder die regel mee te verhuizen.
    @Test
    fun `het alert-token ligt vast`() {
        assertEquals("STELSELDOCUMENT_NIET_GETOETST", StelselregisterAdres.ZONDER_ROOT_ALERT_TOKEN)
    }

    @Test
    fun `met root start de console`() {
        assertDoesNotThrow { controle("prod", root = "pem").controleer(StartupEvent()) }
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    fun `in dev en test mag de root ontbreken en http`(profiel: String) {
        assertDoesNotThrow { controle(profiel, url = "http://localhost:8094").controleer(StartupEvent()) }
    }

    @Test
    fun `buiten dev en test geen http naar het stelselregister`() {
        assertThrows<IllegalArgumentException> { controle("prod", url = "http://stelselregister", root = "pem").controleer(StartupEvent()) }
    }
}
