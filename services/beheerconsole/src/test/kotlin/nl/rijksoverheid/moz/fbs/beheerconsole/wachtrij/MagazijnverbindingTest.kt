package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.runtime.StartupEvent
import io.smallrye.config.SmallRyeConfigBuilder
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.Optional

class MagazijnverbindingTest {

    private fun verbinding(
        url: String?,
        token: String? = null,
        tls: String? = null,
        profiel: String = "prod",
        ingesteld: Map<String, String> = emptyMap(),
        contracten: String? = null,
    ): Magazijnverbinding {
        val config = SmallRyeConfigBuilder().withDefaultValues(ingesteld).build()

        return Magazijnverbinding(
            Optional.ofNullable(url),
            Optional.ofNullable(contracten),
            Optional.ofNullable(token),
            Optional.ofNullable(tls),
            profiel,
            config,
        )
    }

    private fun startlog(verbinding: Magazijnverbinding): String = Logvanger().use { logvanger ->
        verbinding.controleer(StartupEvent())
        logvanger.tekst()
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "  "])
    fun `zonder adres start het portaal, met een melding`(url: String?) {
        val verbinding = verbinding(url)

        assertFalse(verbinding.ingericht)
        assertTrue("WACHTRIJ_NIET_INGERICHT" in startlog(verbinding))
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "  "])
    fun `buiten dev en test is met een adres een token verplicht`(token: String?) {
        val fout = assertThrows<IllegalArgumentException> { verbinding(HTTPS, token).controleer(StartupEvent()) }

        assertTrue("BEHEERPORTAAL_TOKEN" in fout.message.orEmpty(), fout.message)
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "app", "PODNETWERK"])
    fun `buiten dev en test gaat het token niet ongemerkt over http`(tls: String?) {
        val fout = assertThrows<IllegalArgumentException> { verbinding(HTTP, TOKEN, tls).controleer(StartupEvent()) }

        assertTrue("FBS_BEHEERPOORT_TLS" in fout.message.orEmpty(), fout.message)
        assertFalse(TOKEN in fout.message.orEmpty(), "het token staat in de foutmelding")
    }

    @Test
    fun `http met een bewuste keuze start, met een alert-token in de log`() {
        val log = startlog(verbinding(HTTP, TOKEN, "podnetwerk"))

        assertTrue("BEHEERPOORT_ONVERSLEUTELD" in log, log)
        assertFalse(TOKEN in log, "het token staat in de log")
    }

    @Test
    fun `https met een token start zonder melding`() {
        assertEquals("", startlog(verbinding(HTTPS, TOKEN)))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "quarkus.tls.trust-all=true",
            "quarkus.tls.trust-all=1",
            "quarkus.tls.trust-all=yes",
            "quarkus.tls.beheer.trust-all=on",
            "quarkus.tls.hostname-verification-algorithm=NONE",
            "quarkus.tls.beheer.trust-all=true",
            "quarkus.tls.\"beheer\".trust-all=true",
            "quarkus.tls.beheer.hostname-verification-algorithm=none",
            "quarkus.rest-client.verify-host=false",
            "quarkus.rest-client.magazijn-beheerpoort.verify-host=false",
            "quarkus.rest-client.verify-host=0",
            "quarkus.rest-client.magazijn-beheerpoort.verify-host=no",
            "quarkus.rest-client.magazijn-beheerpoort.hostname-verifier=io.quarkus.restclient.NoopHostnameVerifier",
        ],
    )
    fun `https zonder controle van het certificaat start niet`(instelling: String) {
        val (sleutel, waarde) = instelling.split("=")

        for (naam in listOf("quarkus.rest-client.tls-configuration-name", "quarkus.rest-client.magazijn-beheerpoort.tls-configuration-name")) {
            val fout = assertThrows<IllegalArgumentException> {
                verbinding(HTTPS, TOKEN, ingesteld = mapOf(naam to "beheer", sleutel to waarde)).controleer(StartupEvent())
            }

            assertTrue(sleutel in fout.message.orEmpty(), fout.message)
        }
    }

    @Test
    fun `een eigen uitgever, of een onveilige TLS-configuratie van een andere client, staat https niet in de weg`() {
        val ingesteld = mapOf(
            "quarkus.rest-client.magazijn-beheerpoort.tls-configuration-name" to "beheer",
            "quarkus.tls.beheer.trust-all" to "false",
            "quarkus.tls.beheer.hostname-verification-algorithm" to "HTTPS",
            "quarkus.tls.anders.trust-all" to "true",
            "quarkus.rest-client.verify-host" to "yes",
        )

        assertEquals("", startlog(verbinding(HTTPS, TOKEN, ingesteld = ingesteld)))
    }

    @ParameterizedTest
    @ValueSource(strings = ["test-magazijna:28090", "magazijn", "ftp://magazijn", "https://", "http:///pad", " http://magazijn:28090", "http://magazijn:28090\n"])
    fun `een onbruikbaar adres houdt de start tegen, ook in dev`(url: String) {
        for (profiel in listOf("dev", "prod")) {
            val fout = assertThrows<IllegalArgumentException> { verbinding(url, TOKEN, "podnetwerk", profiel).controleer(StartupEvent()) }

            assertTrue("geen volledige URL" in fout.message.orEmpty(), fout.message)
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["dev", "test"])
    fun `in dev en test mag het zonder token en over http`(profiel: String) {
        val verbinding = verbinding(HTTP, profiel = profiel)

        assertDoesNotThrow { verbinding.controleer(StartupEvent()) }
        assertTrue(verbinding.ingericht)
        assertNull(verbinding.autorisatie)
    }

    // Het doorgeefluik krijgt hetzelfde token, dus ook een adres daarvoor mag het niet laten uitlekken.
    @ParameterizedTest
    @ValueSource(strings = ["", HTTPS])
    fun `voor het doorgeefluik gelden dezelfde eisen, met of zonder beheerpoort`(beheerpoort: String) {
        fun fout(contracten: String, token: String? = TOKEN, tls: String? = null, ingesteld: Map<String, String> = emptyMap()) =
            assertThrows<IllegalArgumentException> {
                verbinding(beheerpoort, token, tls, ingesteld = ingesteld, contracten = contracten).controleer(StartupEvent())
            }.message.orEmpty()

        val onveilig = mapOf("quarkus.rest-client.contracten-doorgeefluik.verify-host" to "false")

        assertTrue("MAGAZIJN_CONTRACTEN_URL is geen volledige URL" in fout("doorgeefluik:9180"))
        assertTrue("MAGAZIJN_CONTRACTEN_URL begint niet met https://" in fout("http://doorgeefluik:9180"))
        assertTrue("contracten-doorgeefluik.verify-host" in fout("https://doorgeefluik:9180", ingesteld = onveilig))
        assertTrue("BEHEERPORTAAL_TOKEN" in fout("https://doorgeefluik:9180", token = null))
    }

    @Test
    fun `het doorgeefluik is ingericht zodra er een adres is, los van de beheerpoort`() {
        assertFalse(verbinding(HTTPS, TOKEN).contractenIngericht)
        assertFalse(verbinding(HTTPS, TOKEN, contracten = " ").contractenIngericht)

        val alleenContracten = verbinding(null, TOKEN, "podnetwerk", contracten = "http://doorgeefluik:9180")

        assertTrue(alleenContracten.contractenIngericht)
        assertFalse(alleenContracten.ingericht)

        val log = startlog(alleenContracten)

        assertTrue("BEHEERPOORT_ONVERSLEUTELD" in log && "MAGAZIJN_CONTRACTEN_URL" in log, log)
        assertTrue("WACHTRIJ_NIET_INGERICHT" in log, log)
    }

    @Test
    fun `het token gaat als bearer mee, zonder witruimte eromheen`() {
        assertEquals("Bearer $TOKEN", verbinding(HTTPS, " $TOKEN\n").autorisatie)
    }

    private companion object {
        const val HTTPS = "https://magazijn.example:28090"
        const val HTTP = "http://test-magazijna:28090"
        const val TOKEN = "een-token-van-minstens-32-tekens-lang"
    }
}
