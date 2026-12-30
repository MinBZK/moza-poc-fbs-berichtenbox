package nl.rijksoverheid.moz.fbs.berichtenmagazijn.retention

import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekMeting
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekafwijkingen
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Commituitkomst
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import java.time.Duration
import java.time.Instant
import java.time.Period
import java.time.ZoneOffset

/**
 * Orchestreert de retentie-run: claim batches via [HardDeleteTransactionalOps.claim],
 * verwijder per bericht via [HardDeleteTransactionalOps.deleteOne] en log één
 * LDV-record per bericht via [HardDeleteLdvLogger.logHardDelete].
 *
 * De loop stopt zodra:
 *  - een batch leeg is, of
 *  - een batch niet vol is (impliciet: minder kandidaten dan `batchGrootte` over), of
 *  - een hele batch mislukt; de volgende claim levert dan dezelfde berichten op, of
 *  - het totaal-geteld `MAX_PER_RUN` bereikt (veiligheidsplafond tegen ongelimiteerde runs).
 *
 * Multi-pod-veiligheid: claim gebruikt `FOR UPDATE SKIP LOCKED`. Pods kunnen dus
 * simultaan vuren maar claimen disjuncte rij-sets. Een lege claim → andere pod
 * is sneller / niets te doen.
 */
@ApplicationScoped
class HardDeleteService(
    private val ops: HardDeleteTransactionalOps,
    private val ldv: HardDeleteLdvLogger,
    private val config: RetentionConfig,
    private val meting: HardDeleteMeting,
    private val afwijkingen: Logboekafwijkingen,
) {

    private val log = Logger.getLogger(HardDeleteService::class.java)

    data class RunResultaat(
        val totaalVerwijderd: Int,
        val fouten: Int,
        val ldvFouten: Int,
        val durationMs: Long,
    )

    private enum class KandidaatUitkomst { VERWIJDERD, VERWIJDERD_LDV_FOUT, OVERGESLAGEN, FOUT }

    /** De stand van één ronde; telt elke uitkomst meteen ook in de meting. */
    private inner class Telling {
        var totaal = 0
            private set
        var fouten = 0
            private set
        var ldvFouten = 0
            private set

        fun tel(uitkomst: KandidaatUitkomst) {
            when (uitkomst) {
                KandidaatUitkomst.VERWIJDERD -> {
                    totaal++
                    meting.verwijderd()
                }

                KandidaatUitkomst.VERWIJDERD_LDV_FOUT -> {
                    totaal++
                    ldvFouten++
                    meting.verwijderd()
                    meting.logboekfout()
                }

                KandidaatUitkomst.OVERGESLAGEN -> {}

                KandidaatUitkomst.FOUT -> {
                    fouten++
                    meting.wisfout()
                }
            }
        }
    }

    fun run(): RunResultaat {
        val start = Instant.now()
        val receiptDeadline = subtract(start, config.minimaleLeeftijd())
        val softDeleteDeadline = subtract(start, config.minimaleSoftDeleteLeeftijd())
        val batchSize = config.batchGrootte()

        val telling = Telling()

        loop@ while (telling.totaal < MAX_PER_RUN) {
            val candidates = ops.claim(
                receiptDeadline = receiptDeadline,
                softDeleteDeadline = softDeleteDeadline,
                batchSize = remainingBatchSize(telling.totaal, batchSize),
            )

            if (candidates.isEmpty()) break

            val foutenVooraf = telling.fouten

            for (candidate in candidates) {
                telling.tel(verwijderEnLog(candidate))

                if (telling.totaal >= MAX_PER_RUN) {
                    log.infof("hard-delete reached MAX_PER_RUN (%d) — restant in volgende cron-tick", MAX_PER_RUN)
                    break@loop
                }
            }

            if (candidates.size < batchSize || telling.fouten - foutenVooraf == candidates.size) break
        }

        val einde = Instant.now()
        val durationMs = Duration.between(start, einde).toMillis()
        val resultaat = RunResultaat(telling.totaal, telling.fouten, telling.ldvFouten, durationMs)

        meting.ronde(resultaat, einde)
        meetAchterstand(receiptDeadline, softDeleteDeadline)
        log.infof(
            "hard-delete run finished totaalVerwijderd=%d fouten=%d ldvFouten=%d durationMs=%d",
            telling.totaal,
            telling.fouten,
            telling.ldvFouten,
            durationMs,
        )

        return resultaat
    }

    /**
     * Ook bij de start, niet alleen na een ronde: de tijdstippen van de rondes leven in het geheugen
     * en beginnen na elke herstart op nul, de achterstand staat in de database. Zo is een taak die
     * nooit draait ook zichtbaar als de pods vaker herstarten dan de cron vuurt.
     */
    fun bijStart(@Observes start: StartupEvent) {
        val nu = Instant.now()

        meetAchterstand(subtract(nu, config.minimaleLeeftijd()), subtract(nu, config.minimaleSoftDeleteLeeftijd()))
    }

    /**
     * Een fout hier laat de ronde zelf staan: die is al gedaan, en de meetwaarde houdt dan de vorige
     * stand.
     */
    private fun meetAchterstand(receiptDeadline: Instant, softDeleteDeadline: Instant) {
        val aantal = meetOfNull("Telling van de wachtende berichten") {
            ops.telWachtend(receiptDeadline, softDeleteDeadline)
        }
        val oudste = meetOfNull("Meting van de oudste achterstand") {
            ops.oudsteAchterstand(
                receiptDeadline,
                softDeleteDeadline,
                config.minimaleLeeftijd(),
                config.minimaleSoftDeleteLeeftijd(),
            )
        }

        meting.achterstand(aantal, oudste)
    }

    private fun meetOfNull(wat: String, meet: () -> Long): Long? = try {
        meet()
    } catch (ex: RuntimeException) {
        log.warnf(Foutspoor.van(ex), "%s voor het definitief wissen mislukt", wat)
        null
    }

    /**
     * Verwijdert één kandidaat en logt het LDV-record. Fouten per kandidaat blijven
     * geïsoleerd: een mislukte delete of LDV-write stopt de run niet, maar telt mee
     * in de uitkomst zodat [run] ze in [RunResultaat] rapporteert.
     */
    private fun verwijderEnLog(candidate: HardDeleteKandidaat): KandidaatUitkomst {
        var deletedRows = 0

        try {
            ops.deleteOne(candidate) { deletedRows = it }
        } catch (ex: Exception) {
            // Zonder gewiste rij is er geen commit die het bericht alsnog weghaalt.
            if (deletedRows > 0 && Commituitkomst.onzeker(ex)) return naOnzekereCommit(candidate, ex)

            log.errorf(
                Foutspoor.van(ex),
                "hard-delete failed berichtId=%s ontvangerType=%s",
                candidate.berichtId,
                candidate.ontvangerType,
            )

            return KandidaatUitkomst.FOUT
        }

        if (deletedRows == 0) {
            log.warnf(
                "hard-delete affected 0 rows berichtId=%s — overgeslagen door andere pod?",
                candidate.berichtId,
            )

            return KandidaatUitkomst.OVERGESLAGEN
        }

        return legVast(candidate)
    }

    /**
     * De database kan het bericht toch gewist hebben. De volgende ronde vindt het dan niet meer, dus een
     * ontbrekende logregel komt alleen hier nog goed. Draait de database de commit terug en wist een andere
     * pod het bericht direct daarna, dan leggen beide het vast: liever een logregel te veel dan een te weinig.
     */
    private fun naOnzekereCommit(candidate: HardDeleteKandidaat, commitfout: Exception): KandidaatUitkomst {
        val gewist = try {
            ops.isGewist(candidate)
        } catch (ex: Exception) {
            commitfout.addSuppressed(ex)
            null
        }

        if (gewist == true) return legVast(candidate)

        if (gewist == false) {
            log.errorf(
                Foutspoor.van(commitfout),
                "hard-delete failed berichtId=%s ontvangerType=%s",
                candidate.berichtId,
                candidate.ontvangerType,
            )
        } else {
            log.errorf(
                Foutspoor.van(commitfout),
                "%s: onbekend of het bericht gewist is, geen logregel; berichtId=%s ontvangerType=%s",
                LDV_ALERT_TOKEN,
                candidate.berichtId,
                candidate.ontvangerType,
            )
            afwijkingen.meld(LogboekMeting.Waarschuwing.WISSEN_ONTBREEKT, "wissen berichtId=${candidate.berichtId}, onbekend of het gewist is")
        }

        return KandidaatUitkomst.FOUT
    }

    private fun legVast(candidate: HardDeleteKandidaat): KandidaatUitkomst =
        try {
            ldv.logHardDelete(candidate)
            KandidaatUitkomst.VERWIJDERD
        } catch (ex: Exception) {
            log.errorf(
                Foutspoor.van(ex),
                "%s: LDV-write failed na hard-delete berichtId=%s ontvangerType=%s",
                LDV_ALERT_TOKEN,
                candidate.berichtId,
                candidate.ontvangerType,
            )
            afwijkingen.meld(LogboekMeting.Waarschuwing.WISSEN_ONTBREEKT, "wissen berichtId=${candidate.berichtId}")
            KandidaatUitkomst.VERWIJDERD_LDV_FOUT
        }

    private fun remainingBatchSize(totaal: Int, batchSize: Int): Int =
        minOf(batchSize, MAX_PER_RUN - totaal)

    /**
     * `Instant.minus(Period)` werkt niet — `Period` heeft date-units (jaren/maanden)
     * die `Instant` niet kent. We rekenen daarom via `OffsetDateTime` op UTC, wat
     * leap-jaar-correct is voor `P7Y` etc.
     */
    private fun subtract(instant: Instant, period: Period): Instant =
        instant.atOffset(ZoneOffset.UTC).minus(period).toInstant()

    companion object {
        /** Veiligheidsplafond: nooit meer dan dit aantal verwijderingen per cron-run. */
        const val MAX_PER_RUN = 100_000

        /** Het bericht is definitief weg, of kan dat zijn, zonder logregel van het wissen. */
        const val LDV_ALERT_TOKEN = "LDV_WISSEN_ONTBREEKT"
    }
}
