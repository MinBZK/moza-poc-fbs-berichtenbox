package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Contract
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Contract.SoortEnum
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Contract.StatusEnum
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscContract
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscDienst
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscGeldigheid
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscGrant
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscHandtekening
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscHandtekeningen
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscInhoud
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscNaam
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.FscPeer
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant

class ContractoverzichtTest {

    private val nu = Instant.parse("2027-01-01T00:00:00Z")

    private val overzicht = Contractoverzicht(EIGEN, Bronlezer("De FSC-manager", "Contracten", "het certificaat"), nu)

    private fun dag(dagen: Long) = nu.epochSecond + dagen * 86_400

    private fun publicatie(dienst: String = "berichtenmagazijn") =
        FscGrant("GRANT_TYPE_SERVICE_PUBLICATION", FscDienst(dienst, EIGEN), FscPeer(DIRECTORY), null)

    private fun verbinding(aanbieder: String, afnemer: String, dienst: String = "berichtenmagazijn", type: String = "GRANT_TYPE_SERVICE_CONNECTION") =
        FscGrant(type, FscDienst(dienst, aanbieder), null, FscPeer(afnemer))

    private fun contract(
        vararg grants: FscGrant,
        staat: String = "VALID",
        van: Long = -10,
        tot: Long = 300,
        peers: List<String> = listOf(EIGEN, DIRECTORY, ANDER),
        handtekeningen: FscHandtekeningen? = null,
    ) = FscContract(FscInhoud(FscGeldigheid(dag(van), dag(tot)), grants.toList()), peers, "CONTRACT_STATE_$staat", handtekeningen)

    private fun van(vararg contracten: FscContract): List<Contract> = overzicht.van(contracten.toList())

    @Test
    fun `zonder contracten is het overzicht leeg`() {
        assertEquals(emptyList<Contract>(), van())
    }

    @Test
    fun `de soort en de andere partij volgen uit de rol van het magazijn`() {
        val regels = van(
            contract(verbinding(ANDER, EIGEN, "notificatie")),
            contract(verbinding(EIGEN, ANDER), publicatie()),
            contract(verbinding(ANDER, EIGEN, "profiel", "GRANT_TYPE_DELEGATED_SERVICE_CONNECTION")),
            contract(publicatie("tweede").copy(type = "GRANT_TYPE_DELEGATED_SERVICE_PUBLICATION")),
        )

        assertEquals(
            listOf(
                Triple(SoortEnum.PUBLICATIE, "berichtenmagazijn", DIRECTORY),
                Triple(SoortEnum.PUBLICATIE, "tweede", DIRECTORY),
                Triple(SoortEnum.AANGEBODEN, "berichtenmagazijn", ANDER),
                Triple(SoortEnum.AFGENOMEN, "notificatie", ANDER),
                Triple(SoortEnum.AFGENOMEN, "profiel", ANDER),
            ),
            regels.map { Triple(it.soort, it.dienst, it.partij) },
        )
    }

    @ParameterizedTest
    @CsvSource(
        "VALID,300,GELDIG", "VALID,28,GELDIG", "VALID,27,VERLOOPT_BINNENKORT", "VALID,0,VERLOPEN", "EXPIRED,-1,VERLOPEN",
        "EXPIRED,300,VERLOPEN", "PROPOSED,300,VOORGESTELD", "PROPOSED,-1,VERLOPEN", "REJECTED,300,AFGEWEZEN", "REJECTED,-1,AFGEWEZEN",
        "REVOKED,300,INGETROKKEN", "REVOKED,-1,INGETROKKEN", "NIEUW,300,ONBEKEND",
    )
    fun `de status volgt de staat en de einddatum`(staat: String, tot: Long, verwacht: StatusEnum) {
        val regel = van(contract(publicatie(), staat = staat, tot = tot)).single()

        assertEquals(verwacht, regel.status)
        assertEquals(Instant.ofEpochSecond(dag(-10)), regel.geldigVanaf)
        assertEquals(Instant.ofEpochSecond(dag(tot)), regel.geldigTot)
    }

    // De manager bewaart ook wat al vervangen is; de volgorde waarin hij het geeft, mag niet uitmaken.
    @Test
    fun `per afspraak telt het contract dat nu geldt, en anders het nieuwste`() {
        fun status(vararg contracten: FscContract): StatusEnum {
            val heen = van(*contracten).single()

            assertEquals(heen, overzicht.van(contracten.reversed()).single())

            return heen.status
        }

        val verlopen = contract(publicatie(), staat = "EXPIRED", van = -400, tot = -5)
        val ingetrokken = contract(publicatie(), staat = "REVOKED", van = -30)
        val voorstel = contract(publicatie(), staat = "PROPOSED", van = -1, tot = 600)
        val bijnaOp = contract(publicatie(), van = -5, tot = 10)
        val geldig = contract(publicatie(), van = -20, tot = 200)
        val opvolger = contract(publicatie(), staat = "PROPOSED", van = 20, tot = 400)
        val kortAfgewezen = contract(publicatie(), staat = "REJECTED", van = -3, tot = 50)

        assertEquals(StatusEnum.GELDIG, status(verlopen, geldig, voorstel, bijnaOp))
        assertEquals(StatusEnum.VERLOOPT_BINNENKORT, status(voorstel, bijnaOp, ingetrokken))
        assertEquals(StatusEnum.VOORGESTELD, status(verlopen, voorstel, ingetrokken))
        assertEquals(StatusEnum.INGETROKKEN, status(ingetrokken, verlopen))
        assertEquals(StatusEnum.VERLOOPT_BINNENKORT, status(bijnaOp, opvolger))
        assertEquals(StatusEnum.AFGEWEZEN, status(ingetrokken, kortAfgewezen))
    }

    @Test
    fun `een contract van anderen blijft weg`() {
        assertEquals(emptyList<Contract>(), van(contract(verbinding(ANDER, DIRECTORY), peers = listOf(ANDER, DIRECTORY))))
    }

    @Test
    fun `de naam van de andere partij komt uit haar handtekening, van welke soort ook`() {
        val hand = mapOf(ANDER to FscHandtekening(FscNaam("Ander BV")), EIGEN to FscHandtekening(FscNaam("Eigen")))
        val leeg = mapOf(ANDER to FscHandtekening(FscNaam("")))

        fun naam(handtekeningen: FscHandtekeningen?) =
            van(contract(verbinding(ANDER, EIGEN), handtekeningen = handtekeningen)).single().partijNaam

        assertEquals("Ander BV", naam(FscHandtekeningen(hand, null, null)))
        assertEquals("Ander BV", naam(FscHandtekeningen(emptyMap(), hand, null)))
        assertEquals("Ander BV", naam(FscHandtekeningen(leeg, null, hand)))
        assertNull(naam(FscHandtekeningen(leeg, null, null)))
        assertNull(naam(null))
    }

    // Een half contract overslaan zou lezen als "alles is in orde".
    @Test
    fun `een onvolledig contract is een fout en valt niet stil weg`() {
        val goed = contract(publicatie())
        val inhoud = checkNotNull(goed.content)
        val grant = publicatie()

        val onvolledig = listOf(
            null,
            goed.copy(content = null),
            goed.copy(peers = null),
            goed.copy(state = null),
            goed.copy(content = inhoud.copy(validity = null)),
            goed.copy(content = inhoud.copy(validity = FscGeldigheid(null, dag(1)))),
            goed.copy(content = inhoud.copy(validity = FscGeldigheid(dag(1), null))),
            goed.copy(content = inhoud.copy(grants = null)),
            goed.copy(content = inhoud.copy(grants = listOf(null))),
            contract(grant.copy(type = null)),
            contract(grant.copy(service = null)),
            contract(grant.copy(service = FscDienst(null, EIGEN))),
            contract(grant.copy(directory = null)),
            contract(verbinding(EIGEN, ANDER).copy(outway = null)),
        )

        for (contract in onvolledig) assertThrows<FbsFoutException>(contract.toString()) { overzicht.van(listOf(goed, contract)) }
    }

    private companion object {
        const val EIGEN = "00000000000000100000"
        const val ANDER = "00000001823288444000"
        const val DIRECTORY = "00000000000000000010"
    }
}
