package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.runtime.StartupEvent
import io.smallrye.config.SmallRyeConfigBuilder
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import java.util.Optional
import kotlin.io.path.readText

class MonitoringverbindingTest {

    private fun verbinding(
        prometheus: String? = null,
        grafana: String? = null,
        omgeving: String = "test",
        profiel: String = "prod",
        ingesteld: Map<String, String> = emptyMap(),
    ) = Monitoringverbinding(
        Optional.ofNullable(prometheus),
        Optional.ofNullable(grafana),
        omgeving,
        profiel,
        SmallRyeConfigBuilder().withDefaultValues(ingesteld).build(),
        MagazijnRolvoorvoegsel(Optional.of(Testrollen.MAGAZIJN_A)),
    )

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "  "])
    fun `zonder adressen start het portaal, is er niets ingericht en is er geen link`(adres: String?) {
        val verbinding = verbinding(adres, adres)

        assertDoesNotThrow { verbinding.controleer(StartupEvent()) }
        assertEquals(false, verbinding.ingericht)
        assertNull(verbinding.dashboard())
    }

    @ParameterizedTest
    @ValueSource(strings = ["prometheus:9090", "prometheus", "ftp://prometheus", "http://", " http://prometheus:9090", "http://prometheus:9090\n", "https://kijker:geheim@monitoring"])
    fun `een adres dat geen volledige URL is, houdt de start tegen en noemt de instelling`(adres: String) {
        val prometheus = assertThrows<IllegalArgumentException> { verbinding(prometheus = adres).controleer(StartupEvent()) }
        val grafana = assertThrows<IllegalArgumentException> { verbinding(grafana = adres).controleer(StartupEvent()) }

        assertTrue("BEHEERPORTAAL_PROMETHEUS_URL" in prometheus.message.orEmpty())
        assertTrue("BEHEERPORTAAL_GRAFANA_URL" in grafana.message.orEmpty())
        assertFalse("geheim" in prometheus.message.orEmpty() + grafana.message.orEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["http://monitoring:9090", "HTTPS://monitoring.example"])
    fun `met volledige adressen start het portaal`(adres: String) {
        val verbinding = verbinding(adres, adres)

        assertDoesNotThrow { verbinding.controleer(StartupEvent()) }
        assertTrue(verbinding.ingericht)
    }

    @ParameterizedTest
    @CsvSource(
        "http://prometheus:9090, test, prod, PROMETHEUS_ONVERSLEUTELD",
        "HTTP://prometheus:9090, test, staging, PROMETHEUS_ONVERSLEUTELD",
        "https://prometheus, onbekend, prod, MEETGEGEVENS_OMGEVING_ONBEKEND",
        "https://prometheus, test, prod,",
        "http://prometheus:9090, onbekend, prod, MEETGEGEVENS_OMGEVING_ONBEKEND PROMETHEUS_ONVERSLEUTELD",
        "http://prometheus:9090, onbekend, dev,",
        "http://prometheus:9090, onbekend, test,",
        ", onbekend, prod,",
    )
    fun `de start waarschuwt voor een verbinding zonder TLS en voor een onbekende omgeving`(adres: String?, omgeving: String, profiel: String, markers: String?) {
        val tekst = Logvanger().use { logvanger ->
            verbinding(adres, omgeving = omgeving, profiel = profiel).controleer(StartupEvent())
            logvanger.tekst()
        }

        assertEquals(markers?.split(" ").orEmpty(), MARKERS.filter { it in tekst })
    }

    @Test
    fun `de onbekende omgeving is de standaard uit de configuratie`() {
        val instellingen = Path.of("src/main/resources/application.properties").readText()

        assertTrue("\nfbs.meetgegevens.omgeving=\${DEPLOYMENT_NAME:onbekend}\n" in instellingen)
    }

    @ParameterizedTest
    @CsvSource("quarkus.tls.trust-all, true", "quarkus.rest-client.prometheus.verify-host, false")
    fun `een client die het certificaat van Prometheus niet controleert, houdt de start tegen`(sleutel: String, waarde: String) {
        val verbinding = verbinding("https://prometheus", ingesteld = mapOf(sleutel to waarde))

        val fout = assertThrows<IllegalArgumentException> { verbinding.controleer(StartupEvent()) }

        assertTrue(sleutel in fout.message.orEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["https://grafana.example", "https://grafana.example/"])
    fun `de link gaat naar het eigen magazijn in de eigen omgeving, met vreemde tekens gecodeerd`(grafana: String) {
        val link = verbinding(grafana = grafana, omgeving = "a&b=c {d}").dashboard()

        assertEquals(
            "https://grafana.example/d/fbs-berichtenmagazijn?var-omgeving=a%26b%3Dc+%7Bd%7D&var-magazijn=${Testrollen.MAGAZIJN_A}",
            link.toString(),
        )
    }

    // De uid en de variabelen zijn het contract met het dashboard; wijzigt het daar, dan breekt de link stil.
    @Test
    fun `het dashboard bestaat en kent de variabelen uit de link`() {
        val link = checkNotNull(verbinding(grafana = "https://grafana.example").dashboard())
        val dashboard = ObjectMapper().readTree(Path.of("../../beheer/dashboards/berichtenmagazijn.json").toFile())
        val variabelen = dashboard["templating"]["list"].map { "var-${it["name"].asText()}" }

        assertEquals(link.path.substringAfterLast('/'), dashboard["uid"].asText())
        assertTrue(variabelen.containsAll(link.query.split('&').map { it.substringBefore('=') }), variabelen.toString())
        // Hernoemt het magazijn de meetwaarde, dan zegt BeheerbestandenTest daar dat het dashboard mee moet.
        assertTrue("fbs_afhankelijkheid_aanroep_seconds_count{dienst=\\\"berichtenmagazijn\\\"" in dashboard.toString())
    }

    private companion object {
        val MARKERS = listOf(Monitoringverbinding.OMGEVING_ONBEKEND, Monitoringverbinding.ONVERSLEUTELD)
    }
}
