package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import io.quarkus.runtime.ShutdownEvent
import io.quarkus.scheduler.Scheduled
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import java.time.Clock
import java.util.concurrent.LinkedBlockingDeque

/**
 * De werklijst van gevallen waarin het logboek en de werkelijkheid uiteenlopen.
 *
 * Een geval gaat eerst in het geheugen en pas daarna naar de database: het ontstaat vaak juist doordat de
 * database hapert, en de fout van de aanroeper mag er niet op wachten of door vervangen worden. Valt de pod
 * hard weg, dan gaat verloren wat nog niet bewaard was; de logregel met de alertcode staat er dan nog wel.
 */
@ApplicationScoped
class Logboekafwijkingen(private val opslag: LogboekafwijkingOpslag, private val klok: Clock) {

    private val log = Logger.getLogger(Logboekafwijkingen::class.java)

    private val wachtend = LinkedBlockingDeque<Logboekafwijking>(MAX_WACHTEND)

    /** Om bij een storing één keer te waarschuwen in plaats van elke ronde. */
    private var hapert = false

    /**
     * Telt het geval, voor de melding, en zet het op de werklijst. [betreft] identificeert de verwerking, en
     * bevat nooit een gegeven van een ontvanger. Gooit niet.
     */
    fun meld(soort: LogboekMeting.Waarschuwing, betreft: String) {
        LogboekMeting.waarschuwing(soort)

        if (!wachtend.offer(Logboekafwijking(klok.instant(), soort, betreft.take(MAX_BETREFT)))) {
            log.errorf("%s: de wachtrij is vol; alleen de log noemt dit geval (%s, %s)", NIET_BEWAARD, soort.code, betreft)
        }
    }

    // Een onzekere commit kan een geval dubbel op de lijst zetten; dat is beter dan het te missen.
    @Scheduled(
        every = "{magazijn.logboekafwijkingen.interval}",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP,
        identity = "logboekafwijkingen-bewaren",
    )
    @Synchronized
    fun bewaar() {
        while (true) {
            val afwijking = wachtend.peek() ?: break

            try {
                opslag.bewaar(afwijking)
            } catch (@Suppress("TooGenericExceptionCaught") ex: Exception) {
                if (!hapert) log.warnf(Foutspoor.van(ex), "%d logboekafwijkingen nog niet bewaard; volgende ronde opnieuw", wachtend.size)

                hapert = true

                return
            }

            wachtend.remove()
        }

        hapert = false
    }

    fun stop(@Observes stoppen: ShutdownEvent) {
        bewaar()

        if (wachtend.isNotEmpty()) log.errorf("%s: %d gevallen bij het stoppen; alleen de log noemt ze", NIET_BEWAARD, wachtend.size)
    }

    companion object {
        /** Stabiel token voor alert-routing op een geval dat niet op de werklijst komt. */
        const val NIET_BEWAARD = "LOGBOEKAFWIJKING_NIET_BEWAARD"

        const val MAX_WACHTEND = 10_000

        /** De breedte van de kolom. */
        const val MAX_BETREFT = 500
    }
}
