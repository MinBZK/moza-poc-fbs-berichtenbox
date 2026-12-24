package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import org.eclipse.microprofile.config.Config
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.net.URI
import java.util.Optional

/**
 * Hoe dit portaal de FSC-manager van zijn magazijn bereikt. Alleen een magazijn dat FSC gebruikt heeft er
 * een, dus zonder adres start het portaal gewoon.
 *
 * Met een adres heeft het portaal een certificaat van de interne CA. De manager kent geen rol die alleen
 * mag lezen: met dat certificaat zijn ook contracten te tekenen en in te trekken. Dat risico is
 * geaccepteerd (`docs/beheerportaal-api.md`), en de log noemt het bij elke start met [KAN_WIJZIGEN]. Een
 * verbinding die het certificaat van de manager niet controleert, houdt de start tegen, in elk profiel.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Managerverbinding(
    @ConfigProperty(name = "quarkus.rest-client.${ContractenClient.CONFIG}.url") url: Optional<String>,
    private val config: Config,
) {

    private val log = Logger.getLogger(Managerverbinding::class.java)

    // Zonder trim, want zo leest de client hem ook: een newline eromheen maakt het adres onbruikbaar.
    private val adres = url.orElse("")

    val ingericht: Boolean = adres.isNotBlank()

    fun controleer(@Observes start: StartupEvent) {
        if (!ingericht) return

        val gelezen = runCatching { URI(adres) }.getOrNull()

        require(gelezen?.scheme.equals("https", ignoreCase = true) && !gelezen?.host.isNullOrEmpty()) {
            "$INSTELLING is geen volledige https-URL: verwacht https://<host>:<poort>, zonder witruimte eromheen"
        }

        require(config.propertyNames.any { it.startsWith(SLEUTELOPSLAG) }) {
            "$INSTELLING is gezet zonder clientcertificaat: de FSC-manager weigert dan elk verzoek. Zet " +
                "QUARKUS_TLS_FSCMANAGER_KEY_STORE_PEM_PORTAAL_CERT en QUARKUS_TLS_FSCMANAGER_KEY_STORE_PEM_PORTAAL_KEY."
        }

        val gebreken = Certificaatcontrole(config).uitgezetDoor(ContractenClient.CONFIG)

        require(gebreken.isEmpty()) {
            "De client controleert het certificaat van de FSC-manager niet (${gebreken.joinToString()}). Leg de interne CA " +
                "vast met QUARKUS_TLS_FSCMANAGER_TRUST_STORE_PEM_CERTS."
        }

        log.warnf("%s: met het certificaat van dit portaal zijn ook FSC-contracten te tekenen en in te trekken", KAN_WIJZIGEN)
    }

    companion object {
        /** Greppable marker voor alert-routing; de operator-handleiding noemt de waarde, dus wijzig ze samen. */
        const val KAN_WIJZIGEN = "FSC_CERTIFICAAT_KAN_WIJZIGEN"

        private const val INSTELLING = "MAGAZIJN_FSC_MANAGER_URL"

        private const val SLEUTELOPSLAG = "quarkus.tls.fscmanager.key-store."
    }
}
