package nl.rijksoverheid.moz.fbs.berichtenmagazijn.validatie

import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Afhankelijkheidmeting

/** Zet de reeksen over de Profiel-service vanaf de start op 0. */
@ApplicationScoped
class ProfielserviceMetingStart {

    fun registreer(@Observes start: StartupEvent, registry: MeterRegistry) {
        Afhankelijkheidmeting.registreer(Afhankelijkheidmeting.PROFIELSERVICE, registry)
    }
}
