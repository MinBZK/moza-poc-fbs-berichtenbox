package nl.rijksoverheid.moz.fbs.berichtenuitvraag

import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import nl.rijksoverheid.moz.fbs.magazijnregister.registreerMeting

/** Toont met welke magazijnen de uitvraag werkt, zodat een verschil met het stelseldocument opvalt. */
@ApplicationScoped
class MagazijnregisterMetingStart {

    fun registreer(@Observes start: StartupEvent, registry: MeterRegistry, register: Magazijnregister) {
        register.registreerMeting(registry)
    }
}
