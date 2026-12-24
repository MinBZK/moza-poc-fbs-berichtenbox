package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.ws.rs.core.UriBuilder
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.net.URI
import java.util.Optional

/**
 * Waar dit portaal de meetgegevens van zijn magazijn leest, en naar welk dashboard het linkt. Beide adressen
 * mogen ontbreken; een adres dat er wel is en niet klopt, houdt de start tegen.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Monitoringverbinding(
    @ConfigProperty(name = "quarkus.rest-client.${PrometheusClient.CONFIG}.url") prometheus: Optional<String>,
    @ConfigProperty(name = "beheerconsole.grafana-url") grafana: Optional<String>,
    @param:ConfigProperty(name = "fbs.meetgegevens.omgeving") val omgeving: String,
    private val magazijn: MagazijnRolvoorvoegsel,
) {

    // Zonder trim, want zo leest de client hem ook: een newline eromheen maakt het adres onbruikbaar.
    private val prometheusadres = prometheus.orElse("")

    private val grafanaadres = grafana.orElse("")

    val ingericht: Boolean = prometheusadres.isNotBlank()

    fun controleer(@Observes start: StartupEvent) {
        vereisAdres("BEHEERPORTAAL_PROMETHEUS_URL", prometheusadres)
        vereisAdres("BEHEERPORTAAL_GRAFANA_URL", grafanaadres)
    }

    /** Het dashboard van het eigen magazijn; `null` als er geen Grafana is ingesteld. */
    fun dashboard(): URI? = if (grafanaadres.isBlank()) null else
        UriBuilder.fromUri(grafanaadres).path("d").path(DASHBOARD)
            .queryParam("var-omgeving", "{omgeving}")
            .queryParam("var-magazijn", "{magazijn}")
            .build(omgeving, magazijn.oin)

    private fun vereisAdres(instelling: String, adres: String) {
        if (adres.isBlank()) return

        val gelezen = runCatching { URI(adres) }.getOrNull()

        require(gelezen?.scheme?.lowercase() in SCHEMAS && !gelezen?.host.isNullOrEmpty()) {
            "$instelling is geen volledige URL: verwacht http(s)://<host>:<poort>, zonder witruimte eromheen"
        }
    }

    private companion object {
        /** De `uid` uit `beheer/dashboards/berichtenmagazijn.json`. */
        const val DASHBOARD = "fbs-berichtenmagazijn"

        val SCHEMAS = setOf("http", "https")
    }
}
