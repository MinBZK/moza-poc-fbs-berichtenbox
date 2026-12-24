package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.runtime.StartupEvent
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import java.util.Optional

class MonitoringverbindingTest {

    private fun verbinding(prometheus: String? = null, grafana: String? = null, omgeving: String = "test") = Monitoringverbinding(
        Optional.ofNullable(prometheus),
        Optional.ofNullable(grafana),
        omgeving,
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
    @ValueSource(strings = ["prometheus:9090", "prometheus", "ftp://prometheus", "http://", " http://prometheus:9090", "http://prometheus:9090\n"])
    fun `een adres dat geen volledige URL is, houdt de start tegen en noemt de instelling`(adres: String) {
        val prometheus = assertThrows<IllegalArgumentException> { verbinding(prometheus = adres).controleer(StartupEvent()) }
        val grafana = assertThrows<IllegalArgumentException> { verbinding(grafana = adres).controleer(StartupEvent()) }

        assertTrue("BEHEERPORTAAL_PROMETHEUS_URL" in prometheus.message.orEmpty())
        assertTrue("BEHEERPORTAAL_GRAFANA_URL" in grafana.message.orEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["http://monitoring:9090", "HTTPS://monitoring.example"])
    fun `met volledige adressen start het portaal`(adres: String) {
        val verbinding = verbinding(adres, adres)

        assertDoesNotThrow { verbinding.controleer(StartupEvent()) }
        assertTrue(verbinding.ingericht)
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
    }
}
