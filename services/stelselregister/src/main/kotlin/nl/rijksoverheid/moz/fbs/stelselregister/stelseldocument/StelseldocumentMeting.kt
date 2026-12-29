package nl.rijksoverheid.moz.fbs.stelselregister.stelseldocument

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import nl.rijksoverheid.moz.fbs.magazijnregister.registreerMeting

/**
 * Meetwaarden over het geldende stelseldocument en de ondertekensleutel, zodat een melding kan
 * volgen vóórdat afnemers een verlopen document weigeren. Tijdstippen in seconden sinds 1970;
 * 0 betekent dat er geen geldend exemplaar is.
 *
 * Elke gauge hier leest bij de scrape de levende toestand, dus geen eigen bijgehouden kopie die kan
 * achterlopen. De reeksen per magazijn uit [registreerMeting] liggen vast vanaf de start.
 */
@ApplicationScoped
class StelseldocumentMeting(
    private val registry: MeterRegistry,
    private val uitgegeven: UitgegevenStelseldocument,
    private val sleutelbron: Sleutelbron,
    private val register: Magazijnregister,
) {

    fun registreer(@Observes start: StartupEvent) {
        Gauge.builder("fbs.stelseldocument.geldig.tot", uitgegeven) {
            tijdstip(it.geldend()?.verlooptOp?.epochSecond)
        }
            .description("Einde van de geldigheid van het geldende stelseldocument (0 = geen)")
            .baseUnit(SECONDEN)
            .strongReference(true)
            .register(registry)
        Gauge.builder("fbs.stelseldocument.uitgegeven.op", uitgegeven) {
            tijdstip(it.geldend()?.uitgegevenOp?.epochSecond)
        }
            .description("Uitgifte van het geldende stelseldocument (0 = geen)")
            .baseUnit(SECONDEN)
            .strongReference(true)
            .register(registry)
        Gauge.builder("fbs.stelseldocument.organisaties", uitgegeven) {
            (it.geldend()?.aantalOrganisaties ?: 0).toDouble()
        }
            .description("Organisaties in het geldende stelseldocument (0 = geen geldend exemplaar)")
            .strongReference(true)
            .register(registry)
        Gauge.builder("fbs.stelseldocument.sleutel.geldig.tot", sleutelbron) {
            it.sleutel.geldigTot.epochSecond.toDouble()
        }
            .description("Het vroegste einde van de certificaatketen van de ondertekensleutel")
            .baseUnit(SECONDEN)
            .tag("herkomst", sleutelbron.sleutel.herkomst.name.lowercase())
            .strongReference(true)
            .register(registry)
        Gauge.builder("fbs.magazijnregister.magazijnen", register) { it.alle().size.toDouble() }
            .description("Ingeschreven magazijnen in het register van deze dienst")
            .strongReference(true)
            .register(registry)
        register.registreerMeting(registry)
    }

    private fun tijdstip(epochSeconde: Long?): Double = (epochSeconde ?: 0L).toDouble()

    private companion object {
        /** Prometheus plakt de eenheid achter de naam: `..._geldig_tot_seconds`. */
        const val SECONDEN = "seconds"
    }
}
