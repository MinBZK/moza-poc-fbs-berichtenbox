package nl.rijksoverheid.moz.fbs.common.afhankelijkheid

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.Timer
import org.jboss.logging.Logger
import java.time.Duration

/**
 * Telt en meet elke aanroep van een dienst waar we van afhangen, met één meetwaarde voor alle diensten:
 * zo tonen dashboards en meldingen ze naast elkaar.
 *
 * Bewust niet in de health checks: een storing bij een ander mag onze eigen pod niet uit de route halen.
 *
 * Een object met de globale registry (Quarkus hangt de zijne daaronder) en geen bean: elke consumer van
 * fbs-common erft de beans daarin, ook een dienst zonder Micrometer.
 */
object Afhankelijkheidmeting {

    const val METER = "fbs.afhankelijkheid.aanroep"

    const val PROFIELSERVICE = "profielservice"

    private val log = Logger.getLogger(Afhankelijkheidmeting::class.java)

    /** Zet elke reeks op 0: een reeks die pas bij het eerste geval verschijnt, mist `increase()`. */
    fun registreer(afhankelijkheid: String, registry: MeterRegistry = Metrics.globalRegistry) {
        Aanroepuitkomst.entries.forEach { timer(afhankelijkheid, it, registry) }
    }

    /** [afhankelijkheid] is een vaste naam uit code of configuratie, nooit iets uit een verzoek. */
    fun meet(
        afhankelijkheid: String,
        uitkomst: Aanroepuitkomst,
        duur: Duration,
        registry: MeterRegistry = Metrics.globalRegistry,
    ) {
        try {
            timer(afhankelijkheid, uitkomst, registry).record(duur)
        } catch (ex: RuntimeException) {
            // De meting mag de uitkomst van de aanroep niet veranderen.
            log.warnf(ex, "Meting van een aanroep mislukt: afhankelijkheid=%s", afhankelijkheid)
        }
    }

    private fun timer(afhankelijkheid: String, uitkomst: Aanroepuitkomst, registry: MeterRegistry): Timer =
        Timer.builder(METER)
            .description("Aanroepen van een andere dienst, met alle pogingen van de client")
            .tag("afhankelijkheid", afhankelijkheid)
            .tag("kant", uitkomst.kant.label)
            .tag("oorzaak", uitkomst.oorzaak)
            .register(registry)
}
