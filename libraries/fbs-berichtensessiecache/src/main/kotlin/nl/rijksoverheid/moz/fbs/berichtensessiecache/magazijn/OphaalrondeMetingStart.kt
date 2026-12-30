package nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn

import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.berichtensessiecache.OphaalrondeMeting

/** Koppelt de meting bij de start aan de ingeschreven magazijnen en hun circuit breaker. */
@ApplicationScoped
internal class OphaalrondeMetingStart(
    private val clientFactory: MagazijnClientFactory,
    private val circuitBreaker: MagazijnCircuitBreaker,
) {

    fun registreer(@Observes start: StartupEvent) =
        OphaalrondeMeting.registreer(clientFactory.getAllMagazijnen().keys, circuitBreaker::stand)
}
