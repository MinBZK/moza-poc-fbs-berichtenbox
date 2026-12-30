package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import io.quarkus.scheduler.Scheduled
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.time.Clock
import java.time.Period
import java.time.ZoneOffset

/**
 * Verwijdert gevallen van de werklijst die langer dan de bewaartermijn geleden zijn afgehandeld. Een open geval
 * vraagt nog om herstel en verdwijnt nooit vanzelf.
 */
@ApplicationScoped
class LogboekafwijkingOpschoner(
    private val opslag: LogboekafwijkingOpslag,
    private val klok: Clock,
    @ConfigProperty(name = "retentie.logboekafwijkingen.bewaartermijn") bewaartermijn: String,
) {

    private val log = Logger.getLogger(LogboekafwijkingOpschoner::class.java)

    private val bewaartermijn: Period = Period.parse(bewaartermijn).also {
        require(!it.isZero && !it.isNegative) { "retentie.logboekafwijkingen.bewaartermijn moet langer zijn dan nul: anders verdwijnt een geval zodra het is afgehandeld" }
    }

    // Een mislukte ronde logt de scheduler zelf; de volgende ronde haalt hem in.
    @Scheduled(
        cron = "{retentie.logboekafwijkingen.cron}",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
        identity = "logboekafwijkingen-opschonen",
    )
    fun ruimOp() {
        val grens = klok.instant().atZone(ZoneOffset.UTC).minus(bewaartermijn).toInstant()
        val verwijderd = opslag.verwijderAfgehandeldVoor(grens)

        if (verwijderd > 0) log.infof("%d afgehandelde logboekafwijkingen verwijderd na de bewaartermijn van %s", verwijderd, bewaartermijn)
    }
}
