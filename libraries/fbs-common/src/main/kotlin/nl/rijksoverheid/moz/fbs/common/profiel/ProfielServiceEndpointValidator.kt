package nl.rijksoverheid.moz.fbs.common.profiel

import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.common.OutboundTlsValidator
import nl.rijksoverheid.moz.fbs.common.STANDAARD_READ_TIMEOUT
import org.eclipse.microprofile.config.inject.ConfigProperty

/**
 * Borgt dat het Profiel-Service-endpoint in productie-achtige profielen TLS
 * (https://) gebruikt. De client stuurt BSN/RSIN/KVK mee in de request-body;
 * onversleuteld verkeer legt die waarde open op het netwerk (BIO 13.2.1 / AVG
 * art. 32). In `dev` en `test` mag http:// voor lokale containers en WireMock.
 *
 * Weigert ook een read-timeout zonder bruikbare grens: anders start de dienst en faalt pas
 * elke aanroep, zonder dat de log de instelling noemt.
 *
 * Delegeert naar [OutboundTlsValidator] en [ProfielClientOpties]; deze klasse bestaat alleen
 * om de config-keys vast te leggen en als `@ApplicationScoped`-bean een startup-event te
 * observeren.
 */
@ApplicationScoped
class ProfielServiceEndpointValidator(
    @param:ConfigProperty(name = "quarkus.rest-client.profiel-service.url") private val endpoint: String,
    @param:ConfigProperty(name = "quarkus.profile") private val profile: String,
    @param:ConfigProperty(name = ProfielClientOpties.READ_TIMEOUT, defaultValue = "${STANDAARD_READ_TIMEOUT}")
    private val readTimeout: Long,
) {

    fun onStartup(@Observes event: StartupEvent) {
        validate(profile, endpoint)
        ProfielClientOpties.idleTimeout(readTimeout)
    }

    companion object {
        private const val CONFIG_KEY = "quarkus.rest-client.profiel-service.url"

        fun validate(profile: String, endpoint: String) {
            OutboundTlsValidator.requireHttps(profile, endpoint, CONFIG_KEY)
        }
    }
}
