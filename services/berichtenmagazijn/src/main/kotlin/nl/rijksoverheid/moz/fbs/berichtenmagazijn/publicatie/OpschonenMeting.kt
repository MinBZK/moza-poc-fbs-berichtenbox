package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.runtime.Startup
import jakarta.enterprise.context.ApplicationScoped
import java.time.Clock
import java.util.concurrent.atomic.AtomicLong

/**
 * Meetwaarden van het opschonen van de outbox, zodat een falende én een uitblijvende ronde opvalt.
 *
 * De tijdstippen gelden per pod: `max()` over de pods geeft de laatste ronde van het magazijn.
 *
 * `@Startup`: de reeksen staan zo vanaf de start op 0. Een ronde die nooit draait, levert anders geen
 * reeks om op te melden, en het dashboard (`increase()`) mist anders de eerste fout.
 */
@Startup
@ApplicationScoped
class OpschonenMeting(registry: MeterRegistry, private val clock: Clock) {

    private val laatsteRonde = AtomicLong()

    private val laatsteGeslaagdeRonde = AtomicLong()

    private val fouten: Counter = Counter.builder("fbs.publicatie.opschonen.fouten")
        .description("Rondes van het opschonen van de outbox die mislukten")
        .register(registry)

    init {
        Gauge.builder("fbs.publicatie.opschonen.laatste.ronde", laatsteRonde) { it.get().toDouble() }
            .description("Einde van de laatste ronde, ook een mislukte, sinds 1970 (0 = nog geen)")
            .baseUnit(SECONDEN)
            .register(registry)
        Gauge.builder("fbs.publicatie.opschonen.laatste.geslaagde.ronde", laatsteGeslaagdeRonde) { it.get().toDouble() }
            .description("Einde van de laatste geslaagde ronde, sinds 1970 (0 = nog geen)")
            .baseUnit(SECONDEN)
            .register(registry)
    }

    fun geslaagd() {
        val nu = clock.instant().epochSecond

        // Deze eerst: een scrape tussen de twee regels zou de ronde anders als mislukt zien.
        laatsteGeslaagdeRonde.set(nu)
        laatsteRonde.set(nu)
    }

    fun mislukt() {
        fouten.increment()
        laatsteRonde.set(clock.instant().epochSecond)
    }

    private companion object {
        /** Prometheus plakt de eenheid achter de naam: `..._laatste_ronde_seconds`. */
        const val SECONDEN = "seconds"
    }
}
