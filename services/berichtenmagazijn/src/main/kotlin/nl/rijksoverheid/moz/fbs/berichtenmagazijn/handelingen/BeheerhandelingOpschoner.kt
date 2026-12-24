package nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen

import io.quarkus.scheduler.Scheduled
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.time.Clock
import java.time.Period
import java.time.ZoneOffset

/**
 * Verwijdert het spoor van beheerhandelingen na de bewaartermijn. Het bevat wie iets deed, een
 * persoonsgegeven van de beheerder, en blijft daarom niet langer staan dan afgesproken.
 */
@ApplicationScoped
class BeheerhandelingOpschoner(
    private val opslag: BeheerhandelingOpslag,
    private val klok: Clock,
    @ConfigProperty(name = "retentie.beheerhandelingen.bewaartermijn") bewaartermijn: String,
) {

    private val log = Logger.getLogger(BeheerhandelingOpschoner::class.java)

    private val bewaartermijn: Period = Period.parse(bewaartermijn).also {
        require(!it.isZero && !it.isNegative) { "retentie.beheerhandelingen.bewaartermijn moet langer zijn dan nul: anders verdwijnt het spoor meteen" }
    }

    // Een mislukte ronde logt de scheduler zelf; de volgende ronde haalt hem in.
    @Scheduled(
        cron = "{retentie.beheerhandelingen.cron}",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
        identity = "beheerhandelingen-opschonen",
    )
    fun ruimOp() {
        val grens = klok.instant().atZone(ZoneOffset.UTC).minus(bewaartermijn).toInstant()
        val verwijderd = opslag.verwijderVoor(grens)

        if (verwijderd > 0) log.infof("%d beheerhandelingen verwijderd na de bewaartermijn van %s", verwijderd, bewaartermijn)
    }
}
