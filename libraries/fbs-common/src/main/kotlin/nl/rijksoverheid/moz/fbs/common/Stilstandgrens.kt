package nl.rijksoverheid.moz.fbs.common

import io.vertx.core.http.HttpClientOptions
import jakarta.ws.rs.ext.ContextResolver
import java.util.concurrent.TimeUnit
import org.eclipse.microprofile.config.ConfigProvider

private const val MAX_READ_TIMEOUT = Int.MAX_VALUE / 2L

/**
 * Na hoeveel milliseconden zonder verkeer een REST-client zijn connection hoort te sluiten. De read-timeout stopt
 * zodra de headers binnen zijn: valt het antwoord daarna stil, dan hangt de aanroep zonder deze grens tot de andere
 * kant sluit.
 *
 * Twee keer de read-timeout, zodat die altijd eerst afgaat zolang de headers er nog niet zijn. Weigert ook 0: dat
 * betekent geen grens. [instelling] is de property die de beheerder dan moet aanpassen.
 *
 * De grens telt vanaf het laatste verkeer en niet vanaf het verzoek: een aanroep duurt zo tot drie keer de
 * read-timeout, en een antwoord dat steeds een paar bytes stuurt valt er niet onder.
 */
fun stilstandgrens(readTimeoutMs: Long, instelling: String): Int {
    require(readTimeoutMs in 1..MAX_READ_TIMEOUT) {
        "$instelling moet tussen 1 en $MAX_READ_TIMEOUT milliseconden liggen, niet $readTimeoutMs"
    }

    return 2 * readTimeoutMs.toInt()
}

/** Geldt alleen terwijl er een verzoek loopt; voor een ongebruikte connection in de pool geldt `connection-ttl`. */
fun HttpClientOptions.sluitBijStilstand(grensMs: Int): HttpClientOptions =
    setIdleTimeout(grensMs).setIdleTimeoutUnit(TimeUnit.MILLISECONDS)

/** Die van de REST-client van Quarkus zelf. */
internal const val STANDAARD_READ_TIMEOUT = 30_000L

/**
 * Zet de grens op een client met `@RegisterRestClient`, via `@RegisterProvider`: twee keer de read-timeout uit
 * [instelling], de volledige naam van de property.
 */
abstract class StilstandClientOpties(
    private val instelling: String,
    private val readTimeout: () -> Long = {
        ConfigProvider.getConfig().getOptionalValue(instelling, Long::class.javaObjectType).orElse(STANDAARD_READ_TIMEOUT)
    },
) : ContextResolver<HttpClientOptions> {

    override fun getContext(type: Class<*>?): HttpClientOptions =
        HttpClientOptions().sluitBijStilstand(stilstandgrens(readTimeout(), instelling))
}
