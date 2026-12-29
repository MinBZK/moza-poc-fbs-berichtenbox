package nl.rijksoverheid.moz.fbs.common

import io.vertx.core.http.HttpClientOptions
import java.util.concurrent.TimeUnit

private const val MAX_READ_TIMEOUT = Int.MAX_VALUE / 2L

/**
 * Na hoeveel milliseconden zonder verkeer een REST-client zijn connection hoort te sluiten. De read-timeout stopt
 * zodra de headers binnen zijn: valt het antwoord daarna stil, dan hangt de aanroep zonder deze grens tot de andere
 * kant sluit.
 *
 * Twee keer de read-timeout, zodat die altijd eerst afgaat zolang de headers er nog niet zijn. Weigert ook 0: dat
 * betekent geen grens. [instelling] is de property die de beheerder dan moet aanpassen.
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
