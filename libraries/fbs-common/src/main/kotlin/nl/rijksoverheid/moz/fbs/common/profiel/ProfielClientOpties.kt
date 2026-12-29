package nl.rijksoverheid.moz.fbs.common.profiel

import nl.rijksoverheid.moz.fbs.common.StilstandClientOpties
import nl.rijksoverheid.moz.fbs.common.stilstandgrens

/**
 * Sluit de connection met de Profiel-service als er te lang niets over gaat, zie [stilstandgrens].
 *
 * Bewust geen `@Timeout` op de methode: die geeft wel de thread vrij, maar niet de connection, en dan raakt de pool
 * vol met aanroepen waar niemand meer op wacht.
 */
class ProfielClientOpties : StilstandClientOpties(READ_TIMEOUT) {

    companion object {
        internal const val READ_TIMEOUT = "quarkus.rest-client.profiel-service.read-timeout"

        internal fun idleTimeout(readTimeout: Long): Int = stilstandgrens(readTimeout, READ_TIMEOUT)
    }
}
