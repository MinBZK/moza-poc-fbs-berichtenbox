package nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Metrics
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes

/**
 * Telt de uitkomst van elke ontvanger-check van [BerichtAutorisatie]. Een piek in weigeringen kan op
 * misbruik wijzen, of op een fout in de keten die de verkeerde ontvanger meestuurt.
 *
 * Alleen de uitkomst als label: de ontvanger is een persoonsgegeven, en een bericht-id geeft een reeks per
 * bericht.
 *
 * De globale registry, omdat [BerichtAutorisatie] geen bean is; Quarkus hangt zijn eigen registry
 * daaronder.
 */
internal object AutorisatieMeting {

    enum class Uitkomst(val label: String) {
        TOEGESTAAN("toegestaan"),
        GEWEIGERD("geweigerd"),
    }

    fun tel(uitkomst: Uitkomst) = teller(uitkomst, Metrics.globalRegistry).increment()

    fun teller(uitkomst: Uitkomst, registry: MeterRegistry): Counter =
        Counter.builder("fbs.autorisatie.besluit")
            .description("Ontvanger-checks op een bericht, per uitkomst")
            .tag("uitkomst", uitkomst.label)
            .register(registry)
}

/** Zet elke teller vanaf de start op 0: `increase()` telt de weigering waarmee een reeks begint niet mee. */
@ApplicationScoped
internal class AutorisatieMetingStart {

    fun registreer(@Observes start: StartupEvent, registry: MeterRegistry) {
        AutorisatieMeting.Uitkomst.entries.forEach { AutorisatieMeting.teller(it, registry) }
    }
}
