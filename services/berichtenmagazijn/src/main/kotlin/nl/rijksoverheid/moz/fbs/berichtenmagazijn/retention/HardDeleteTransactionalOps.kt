package nl.rijksoverheid.moz.fbs.berichtenmagazijn.retention

import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtRepository
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtStatusRepository
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BijlageRepository
import java.time.Instant

/**
 * Per-bericht-delete in een eigen sub-transactie (`REQUIRES_NEW`) zodat een
 * fout op één bericht de andere niet meesleurt. Aparte bean (geen methode op
 * [HardDeleteService]) omdat `@Transactional` op een Kotlin-methode alleen
 * werkt via een CDI-proxy — een interne `this.x()`-call zou de transactie
 * niet starten.
 *
 * Volgorde: bijlagen → status → bericht. FK's zijn RESTRICT, dus child-rijen
 * moeten vóór de parent weg.
 */
@ApplicationScoped
class HardDeleteTransactionalOps(
    private val bijlageRepository: BijlageRepository,
    private val statusRepository: BerichtStatusRepository,
    private val berichtRepository: BerichtRepository,
) {

    /**
     * Claim-call in een eigen transactie. De scheduler-thread heeft van zichzelf
     * geen actieve transactie of CDI request context; de EntityManager-call in
     * [BerichtRepository.claimVoorHardDelete] zou anders falen met
     * `ContextNotActiveException`. `FOR UPDATE SKIP LOCKED` doet zijn werk
     * binnen deze transactie; de locks worden bij commit vrijgegeven — multi-pod
     * correctheid leunt verder op het feit dat een tweede pod die dezelfde rij
     * probeert te claimen 'm na onze [deleteOne]-commit niet meer ziet.
     */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    fun claim(
        receiptDeadline: Instant,
        softDeleteDeadline: Instant,
        batchSize: Int,
    ): List<HardDeleteKandidaat> =
        berichtRepository.claimVoorHardDelete(receiptDeadline, softDeleteDeadline, batchSize)

    /** Eigen transactie om dezelfde reden als [claim]. */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    fun telWachtend(receiptDeadline: Instant, softDeleteDeadline: Instant): Long =
        berichtRepository.telKandidatenVoorHardDelete(receiptDeadline, softDeleteDeadline)

    /** Eigen transactie om dezelfde reden als [claim]. */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    fun oudsteAchterstand(
        receiptDeadline: Instant,
        softDeleteDeadline: Instant,
        minLeeftijd: java.time.Period,
        minSoftDeleteLeeftijd: java.time.Period,
    ): Long =
        berichtRepository.oudsteAchterstandVoorHardDelete(
            receiptDeadline,
            softDeleteDeadline,
            minLeeftijd,
            minSoftDeleteLeeftijd,
        )

    /** Eigen transactie om dezelfde reden als [claim]. */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    fun isGewist(candidate: HardDeleteKandidaat): Boolean = berichtRepository.isGewist(candidate.id)

    /**
     * Geeft het aantal verwijderde bericht-rijen (0 of 1) aan [voorCommit]. Een returnwaarde gaat verloren
     * als de commit mislukt, en juist dan moet de aanroeper weten of er iets te committen viel.
     */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    fun deleteOne(candidate: HardDeleteKandidaat, voorCommit: (Int) -> Unit) {
        bijlageRepository.deleteByBerichtDbId(candidate.id)
        statusRepository.deleteByBerichtDbId(candidate.id)
        voorCommit(berichtRepository.hardDeleteByDbId(candidate.id))
    }
}
