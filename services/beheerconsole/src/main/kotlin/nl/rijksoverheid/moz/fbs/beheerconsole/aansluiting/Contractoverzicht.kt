package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Contract
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscContract
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscGrant
import java.time.Instant

/**
 * Maakt van de contracten van de manager één regel per afspraak: dezelfde soort, dienst en andere partij.
 * De manager bewaart elk contract, ook als er een opvolger is. Zonder dat samenvoegen zou een vernieuwd
 * contract voor altijd als verlopen in beeld blijven.
 */
internal class Contractoverzicht(private val oin: String, private val bron: Bronlezer, private val nu: Instant) {

    fun van(contracten: List<FscContract?>): List<Contract> = contracten
        .map(bron::verplicht)
        .filter { oin in bron.verplicht(it.peers) }
        .flatMap(::regels)
        .groupBy { Triple(it.soort, it.dienst, it.partij) }
        .values
        .map { afspraak -> afspraak.sortedWith(ACTUEELST).first() }
        .sortedWith(compareBy({ it.soort }, { it.dienst }, { it.partij }))

    private fun regels(contract: FscContract): List<Contract> {
        val inhoud = bron.verplicht(contract.content)
        val geldigheid = bron.verplicht(inhoud.validity)
        val vanaf = Instant.ofEpochSecond(bron.verplicht(geldigheid.vanaf))
        val tot = Instant.ofEpochSecond(bron.verplicht(geldigheid.tot))
        val status = status(bron.verplicht(contract.state), tot)

        return bron.verplicht(inhoud.grants).map { gelezen ->
            val grant = bron.verplicht(gelezen)
            val (soort, partij) = rol(grant)

            Contract(soort, bron.verplicht(grant.service?.name), partij, status, vanaf, tot).partijNaam(naam(contract, partij))
        }
    }

    /** Wat het contract voor dit magazijn betekent, en met wie het is. */
    private fun rol(grant: FscGrant): Pair<Contract.SoortEnum, String> {
        val aanbieder = bron.verplicht(grant.service?.peerId)

        return when {
            bron.verplicht(grant.type).endsWith(PUBLICATIE) -> Contract.SoortEnum.PUBLICATIE to bron.verplicht(grant.directory?.peerId)
            aanbieder == oin -> Contract.SoortEnum.AANGEBODEN to bron.verplicht(grant.outway?.peerId)
            else -> Contract.SoortEnum.AFGENOMEN to aanbieder
        }
    }

    // De manager zet een voorstel dat niemand op tijd tekende niet op verlopen; de datum gaat daarom voor.
    private fun status(staat: String, tot: Instant): Contract.StatusEnum = when {
        staat == "CONTRACT_STATE_REVOKED" -> Contract.StatusEnum.INGETROKKEN
        staat == "CONTRACT_STATE_REJECTED" -> Contract.StatusEnum.AFGEWEZEN
        staat == "CONTRACT_STATE_EXPIRED" || !nu.isBefore(tot) -> Contract.StatusEnum.VERLOPEN
        staat == "CONTRACT_STATE_PROPOSED" -> Contract.StatusEnum.VOORGESTELD
        staat != "CONTRACT_STATE_VALID" -> Contract.StatusEnum.ONBEKEND
        verlooptBinnenkort(tot, nu) -> Contract.StatusEnum.VERLOOPT_BINNENKORT
        else -> Contract.StatusEnum.GELDIG
    }

    private fun naam(contract: FscContract, peer: String): String? =
        listOf(contract.signatures?.accept, contract.signatures?.reject, contract.signatures?.revoke)
            .firstNotNullOfOrNull { it?.get(peer)?.peer?.name?.ifBlank { null } }

    private companion object {
        const val PUBLICATIE = "SERVICE_PUBLICATION"

        val GELDIG = setOf(Contract.StatusEnum.GELDIG, Contract.StatusEnum.VERLOOPT_BINNENKORT)

        /** Een geldig contract gaat voor; daarna telt het contract dat het laatst begon. */
        val ACTUEELST: Comparator<Contract> = compareByDescending<Contract> { it.status in GELDIG }
            .thenByDescending { if (it.status in GELDIG) it.geldigTot else it.geldigVanaf }
    }
}
