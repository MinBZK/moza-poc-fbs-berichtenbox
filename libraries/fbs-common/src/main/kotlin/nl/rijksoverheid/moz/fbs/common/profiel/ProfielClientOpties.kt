package nl.rijksoverheid.moz.fbs.common.profiel

import io.vertx.core.http.HttpClientOptions
import jakarta.ws.rs.ext.ContextResolver
import nl.rijksoverheid.moz.fbs.common.sluitBijStilstand
import nl.rijksoverheid.moz.fbs.common.stilstandgrens
import org.eclipse.microprofile.config.ConfigProvider

/**
 * Sluit de connection met de Profiel-service als er te lang niets over gaat, zie [stilstandgrens].
 *
 * Bewust geen `@Timeout` op de methode: die geeft wel de thread vrij, maar niet de connection, en dan raakt de pool
 * vol met aanroepen waar niemand meer op wacht.
 */
class ProfielClientOpties internal constructor(
    private val readTimeout: () -> Long,
) : ContextResolver<HttpClientOptions> {

    constructor() : this({
        ConfigProvider.getConfig().getOptionalValue(READ_TIMEOUT, Long::class.javaObjectType).orElse(STANDAARD_READ_TIMEOUT)
    })

    override fun getContext(type: Class<*>?): HttpClientOptions =
        HttpClientOptions().sluitBijStilstand(idleTimeout(readTimeout()))

    companion object {
        internal const val READ_TIMEOUT = "quarkus.rest-client.profiel-service.read-timeout"

        /** Die van de REST-client van Quarkus zelf. */
        internal const val STANDAARD_READ_TIMEOUT = 30_000L

        internal fun idleTimeout(readTimeout: Long): Int = stilstandgrens(readTimeout, READ_TIMEOUT)
    }
}
