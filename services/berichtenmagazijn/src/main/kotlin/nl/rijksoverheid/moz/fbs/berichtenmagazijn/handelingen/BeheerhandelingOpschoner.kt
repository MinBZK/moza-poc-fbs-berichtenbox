package nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen

import io.quarkus.runtime.Startup
import io.quarkus.scheduler.Scheduled
import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.retention.bewaartermijn
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.time.Clock
import java.time.Period
import java.time.ZoneOffset

/**
 * Verwijdert het spoor van beheerhandelingen na de bewaartermijn. Het bevat wie iets deed, een
 * persoonsgegeven van de beheerder, en blijft daarom niet langer staan dan afgesproken.
 *
 * `@Startup`, zodat een ongeldige bewaartermijn de start tegenhoudt. Anders ontstaat de bean pas bij de eerste ronde,
 * en mislukt die elke nacht zonder dat iemand het merkt.
 */
@Startup
@ApplicationScoped
class BeheerhandelingOpschoner(
    private val opslag: BeheerhandelingOpslag,
    private val klok: Clock,
    @ConfigProperty(name = INSTELLING) bewaartermijn: String,
) {

    private val log = Logger.getLogger(BeheerhandelingOpschoner::class.java)

    private val bewaartermijn: Period = bewaartermijn(INSTELLING, bewaartermijn)

    // Een mislukte ronde logt de scheduler zelf; de volgende ronde haalt hem in.
    @Scheduled(
        cron = "{retentie.beheerhandelingen.cron}",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
        identity = "beheerhandelingen-opschonen",
    )
    fun ruimOp() {
        val grens = klok.instant().atZone(ZoneOffset.UTC).minus(bewaartermijn).toInstant()
        val verwijderd = opslag.verwijderVoor(grens)

        // Ook bij nul: anders is "niets te doen" niet te onderscheiden van "nooit gedraaid".
        log.infof("%d beheerhandelingen verwijderd na de bewaartermijn van %s", verwijderd, bewaartermijn)
    }

    private companion object {
        const val INSTELLING = "retentie.beheerhandelingen.bewaartermijn"
    }
}
