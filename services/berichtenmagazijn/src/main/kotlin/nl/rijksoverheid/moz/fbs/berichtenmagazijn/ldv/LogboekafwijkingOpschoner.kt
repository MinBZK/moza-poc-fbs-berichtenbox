package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import io.quarkus.runtime.Startup
import io.quarkus.scheduler.Scheduled
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.time.Clock
import java.time.Period
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * Verwijdert gevallen van de werklijst die langer dan de bewaartermijn geleden zijn afgehandeld. Een open geval
 * vraagt nog om herstel en verdwijnt nooit vanzelf.
 *
 * `@Startup`, zodat een ongeldige bewaartermijn de start tegenhoudt. Anders ontstaat de bean pas bij de eerste ronde,
 * en mislukt die elke nacht zonder dat iemand het merkt.
 */
@Startup
@ApplicationScoped
class LogboekafwijkingOpschoner(
    private val opslag: LogboekafwijkingOpslag,
    private val klok: Clock,
    @ConfigProperty(name = INSTELLING) bewaartermijn: String,
) {

    private val log = Logger.getLogger(LogboekafwijkingOpschoner::class.java)

    private val bewaartermijn: Period = periode(bewaartermijn).also {
        require(!it.isZero && !it.isNegative) { "$INSTELLING moet langer zijn dan nul: anders verdwijnt een geval zodra het is afgehandeld" }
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

        // Ook bij nul: anders is "niets te doen" niet te onderscheiden van "nooit gedraaid".
        log.infof("%d afgehandelde logboekafwijkingen verwijderd na de bewaartermijn van %s", verwijderd, bewaartermijn)
    }

    private fun periode(waarde: String): Period = try {
        Period.parse(waarde)
    } catch (e: DateTimeParseException) {
        throw IllegalArgumentException("$INSTELLING is geen geldige periode, zoals P1Y: '$waarde'", e)
    }

    private companion object {
        const val INSTELLING = "retentie.logboekafwijkingen.bewaartermijn"
    }
}
