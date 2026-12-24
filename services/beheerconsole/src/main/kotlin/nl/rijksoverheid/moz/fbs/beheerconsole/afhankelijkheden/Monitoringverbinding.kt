package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.ws.rs.core.UriBuilder
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Certificaatcontrole
import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang
import org.eclipse.microprofile.config.Config
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.net.URI
import java.util.Optional

/**
 * Waar dit portaal de meetgegevens van zijn magazijn leest, en naar welk dashboard het linkt. Beide adressen
 * mogen ontbreken; een adres dat er wel is en niet klopt, houdt de start tegen.
 *
 * Prometheus zonder TLS mag, want er gaan geen geheimen of persoonsgegevens over; wie op het netwerk zit, kan
 * de getoonde stand dan wel vervalsen. Elke start buiten dev en test logt daarom [ONVERSLEUTELD]. Met TLS moet
 * de client het certificaat controleren, anders start het portaal niet.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Monitoringverbinding(
    @ConfigProperty(name = "quarkus.rest-client.${PrometheusClient.CONFIG}.url") prometheus: Optional<String>,
    @ConfigProperty(name = "beheerconsole.grafana-url") grafana: Optional<String>,
    @param:ConfigProperty(name = "fbs.meetgegevens.omgeving") val omgeving: String,
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
    private val config: Config,
    private val magazijn: MagazijnRolvoorvoegsel,
) {

    private val log = Logger.getLogger(Monitoringverbinding::class.java)

    // Zonder trim, want zo leest de client hem ook: een newline eromheen maakt het adres onbruikbaar.
    private val prometheusadres = prometheus.orElse("")

    private val grafanaadres = grafana.orElse("")

    val ingericht: Boolean = prometheusadres.isNotBlank()

    fun controleer(@Observes start: StartupEvent) {
        vereisAdres("BEHEERPORTAAL_PROMETHEUS_URL", prometheusadres)
        vereisAdres("BEHEERPORTAAL_GRAFANA_URL", grafanaadres)

        if (!ingericht || profiel in BeheerpoortToegang.PROFIELEN_ZONDER_TOKEN) return

        if (omgeving == ZONDER_OMGEVING) {
            log.warnf("%s: zet FBS_MEETGEGEVENS_OMGEVING op dezelfde waarde als bij het magazijn; nu kunnen omgevingen door elkaar lopen", OMGEVING_ONBEKEND)
        }

        if (URI(prometheusadres).scheme.equals("http", ignoreCase = true)) {
            log.warnf("%s: het portaal leest Prometheus zonder TLS; wie op het netwerk zit, kan de getoonde stand vervalsen", ONVERSLEUTELD)

            return
        }

        val gebreken = Certificaatcontrole(config).uitgezetDoor(PrometheusClient.CONFIG)

        require(gebreken.isEmpty()) { "De client controleert het certificaat van Prometheus niet (${gebreken.joinToString()})" }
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

        // Het adres van Grafana gaat naar de browser van elke gebruiker, en bij Prometheus logt het portaal niet in.
        require(gelezen?.rawUserInfo == null) { "$instelling bevat een gebruikersnaam of wachtwoord; dat kan hier niet" }
    }

    companion object {
        /** Greppable markers voor alert-routing; de operator-handleiding noemt de waarden, dus wijzig ze samen. */
        const val ONVERSLEUTELD = "PROMETHEUS_ONVERSLEUTELD"
        const val OMGEVING_ONBEKEND = "MEETGEGEVENS_OMGEVING_ONBEKEND"

        /** De `uid` uit `beheer/dashboards/berichtenmagazijn.json`. */
        private const val DASHBOARD = "fbs-berichtenmagazijn"

        /** De standaard uit `application.properties`. */
        private const val ZONDER_OMGEVING = "onbekend"

        private val SCHEMAS = setOf("http", "https")
    }
}
