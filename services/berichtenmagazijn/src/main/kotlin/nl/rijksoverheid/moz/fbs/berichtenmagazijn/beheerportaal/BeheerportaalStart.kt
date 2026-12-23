package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang
import nl.rijksoverheid.moz.fbs.common.BeheerpoortTransport
import org.eclipse.microprofile.config.Config
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.util.Optional

/**
 * Controleert bij de start hoe de beheerportaal-API is afgeschermd. Zonder token is de API dicht en
 * start de dienst gewoon; met token moet vastliggen dat het niet leesbaar over het netwerk gaat.
 */
@ApplicationScoped
class BeheerportaalStart(
    @ConfigProperty(name = "fbs.beheerportaal.token") token: Optional<String>,
    @ConfigProperty(name = "fbs.beheerportaal.token-volgend") tokenVolgend: Optional<String>,
    @param:ConfigProperty(name = "fbs.beheerpoort.tls") private val tls: Optional<String>,
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
    private val config: Config,
) {

    private val log = Logger.getLogger(BeheerportaalStart::class.java)

    private val tokens = listOf(token.orElse(null), tokenVolgend.orElse(null))

    fun controleer(@Observes start: StartupEvent) {
        if (BeheerpoortToegang.dichtZonderToken(tokens, profiel)) {
            log.infof("%s: geen BEHEERPORTAAL_TOKEN; de beheerportaal-API weigert elk verzoek", ZONDER_TOKEN)

            return
        }

        if (BeheerpoortTransport.valideer(tls.orElse(null), heeftTls(), profiel)) {
            log.warnf(
                "%s: het token van de beheerportaal-API gaat zonder TLS over het pod-netwerk (fbs.beheerpoort.tls=podnetwerk)",
                BeheerpoortTransport.ONVERSLEUTELD,
            )
        }
    }

    private fun heeftTls(): Boolean = TLS_INSTELLINGEN.any { naam ->
        config.getOptionalValue(naam, String::class.java).filter(String::isNotBlank).isPresent
    }

    private companion object {
        const val ZONDER_TOKEN = "BEHEERPORTAAL_ZONDER_TOKEN"

        val TLS_INSTELLINGEN = listOf(
            "quarkus.management.tls-configuration-name",
            "quarkus.management.ssl.certificate.files",
            "quarkus.management.ssl.certificate.key-store-file",
        )
    }
}
