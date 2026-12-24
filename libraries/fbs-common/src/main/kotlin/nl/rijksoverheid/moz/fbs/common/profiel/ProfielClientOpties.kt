package nl.rijksoverheid.moz.fbs.common.profiel

import io.vertx.core.http.HttpClientOptions
import jakarta.ws.rs.ext.ContextResolver
import org.eclipse.microprofile.config.ConfigProvider
import java.util.concurrent.TimeUnit

/**
 * Sluit de connection met de Profiel-service als er te lang niets over gaat. De read-timeout stopt zodra de headers
 * binnen zijn: valt het antwoord daarna stil, dan hangt de aanroep zonder deze grens tot de andere kant sluit.
 *
 * Bewust geen `@Timeout` op de methode: die geeft wel de thread vrij, maar niet de connection, en dan raakt de pool
 * vol met aanroepen waar niemand meer op wacht.
 *
 * De grens is twee keer de read-timeout, zodat die altijd eerst afgaat zolang de headers er nog niet zijn. Hij geldt
 * alleen terwijl er een verzoek loopt; voor een ongebruikte connection in de pool geldt `connection-ttl`.
 */
class ProfielClientOpties internal constructor(
    private val readTimeout: () -> Long,
) : ContextResolver<HttpClientOptions> {

    constructor() : this({
        ConfigProvider.getConfig().getOptionalValue(READ_TIMEOUT, Long::class.javaObjectType).orElse(STANDAARD_READ_TIMEOUT)
    })

    override fun getContext(type: Class<*>?): HttpClientOptions = HttpClientOptions()
        .setIdleTimeout(idleTimeout(readTimeout()))
        .setIdleTimeoutUnit(TimeUnit.MILLISECONDS)

    companion object {
        internal const val READ_TIMEOUT = "quarkus.rest-client.profiel-service.read-timeout"

        /** Die van de REST-client van Quarkus zelf. */
        internal const val STANDAARD_READ_TIMEOUT = 30_000L

        private const val MAX_READ_TIMEOUT = Int.MAX_VALUE / 2

        /** Weigert ook 0: dat betekent geen grens, en dan hangt een aanroep onbeperkt. */
        internal fun idleTimeout(readTimeout: Long): Int {
            require(readTimeout in 1..MAX_READ_TIMEOUT) {
                "$READ_TIMEOUT moet tussen 1 en $MAX_READ_TIMEOUT milliseconden liggen, niet $readTimeout"
            }

            return 2 * readTimeout.toInt()
        }
    }
}
