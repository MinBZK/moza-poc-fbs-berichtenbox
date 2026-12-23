package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtEntity
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant
import java.util.UUID

class PublicatieDeliveryEntityTest {

    private val berichtId = UUID.randomUUID()
    private val nu = Instant.parse("2026-05-12T10:00:00Z")
    private val berichtEntity = BerichtEntity().apply {
        berichtId = this@PublicatieDeliveryEntityTest.berichtId
    }

    private fun nieuweEntity(): PublicatieDeliveryEntity = PublicatieDeliveryEntity.nieuwe(
        bericht = berichtEntity,
        doel = Publicatiedoel("aanmeld"),
        volgendePoging = nu,
        aangemaaktOp = nu,
    )

    @Test
    fun `markeerGeslaagd vanuit TE_PUBLICEREN zet status en tijdstip`() {
        val entity = nieuweEntity()
        entity.markeerGeslaagd(nu.plusSeconds(10))
        assertEquals(DeliveryStatus.GEPUBLICEERD, entity.status)
        assertEquals(nu.plusSeconds(10), entity.gepubliceerdOp)
        assertNull(entity.laatsteFout)
    }

    @Test
    fun `markeerGeslaagd vanuit MISLUKT faalt`() {
        val entity = nieuweEntity()
        entity.markeerMislukt("definitief", Mislukoorzaak.TIMEOUT, volgendePoging = null)

        assertThrows(IllegalStateException::class.java) {
            entity.markeerGeslaagd(nu)
        }
    }

    @Test
    fun `markeerGeslaagd dubbel uitvoeren faalt`() {
        val entity = nieuweEntity()
        entity.markeerGeslaagd(nu)
        assertThrows(IllegalStateException::class.java) {
            entity.markeerGeslaagd(nu.plusSeconds(1))
        }
    }

    @Test
    fun `markeerMislukt met volgendePoging blijft TE_PUBLICEREN en hoogt pogingen`() {
        val entity = nieuweEntity()
        val later = nu.plusSeconds(30)
        entity.markeerMislukt("retry-baar", Mislukoorzaak.TIMEOUT, volgendePoging = later)
        assertEquals(DeliveryStatus.TE_PUBLICEREN, entity.status)
        assertEquals(1, entity.pogingen)
        assertEquals(later, entity.volgendePoging)
        assertEquals("retry-baar", entity.laatsteFout)
    }

    @Test
    fun `markeerMislukt zonder volgendePoging zet MISLUKT`() {
        val entity = nieuweEntity()
        entity.markeerMislukt("hopeloos", Mislukoorzaak.TIMEOUT, volgendePoging = null)
        assertEquals(DeliveryStatus.MISLUKT, entity.status)
        assertEquals(1, entity.pogingen)
    }

    @Test
    fun `markeerMislukt vanuit GEPUBLICEERD faalt`() {
        val entity = nieuweEntity()
        entity.markeerGeslaagd(nu)
        assertThrows(IllegalStateException::class.java) {
            entity.markeerMislukt("late fout", Mislukoorzaak.TIMEOUT, volgendePoging = null)
        }
    }

    @Test
    fun `markeerMislukt knipt zeer lange fout-tekst af op 4 KiB`() {
        val entity = nieuweEntity()
        val lange = "x".repeat(10_000)
        entity.markeerMislukt(lange, Mislukoorzaak.TIMEOUT, volgendePoging = nu.plusSeconds(1))
        assertNotNull(entity.laatsteFout)
        assertEquals(4_096, entity.laatsteFout!!.length)
    }

    @Test
    fun `toClaim mapt entity-velden naar PublicatieClaim`() {
        val entity = nieuweEntity()
        entity.id = 42L
        val claim = entity.toClaim() as PublicatieClaim
        assertEquals(42L, claim.claimId)
        assertEquals(berichtId, claim.berichtId)
        assertEquals(Publicatiedoel("aanmeld"), claim.doel)
        assertEquals(0, claim.pogingen)
    }

    @ParameterizedTest
    @CsvSource("Geheim Doel,0", "'',0", "aanmeld,-1")
    fun `toClaim van een niet-conforme rij geeft een onleesbare claim, en logt het doel niet`(doel: String, pogingen: Int) {
        val entity = nieuweEntity()
        entity.id = 42L
        entity.doel = doel
        entity.pogingen = pogingen

        val (claim, log) = Logvanger().use { vanger -> entity.toClaim() to vanger.tekst() }

        assertEquals(OnleesbareClaim(42L, berichtId), claim)
        assertTrue(log.contains("Outbox-rij niet-conform: claimId=42"), log)
        assertFalse(log.contains("Geheim Doel"), log)
    }

    // Een eerdere HTTP-fout mag niet blijven staan naast een latere time-out, en ook niet na succes.
    @Test
    fun `de oorzaak en de status horen altijd bij de laatste poging`() {
        val entity = PublicatieDeliveryEntity()
        val later = Instant.parse("2026-12-01T12:00:00Z")

        entity.markeerMislukt("eerst", Mislukoorzaak.HTTP_FOUT, volgendePoging = later, httpStatus = 503)
        entity.markeerMislukt("daarna", Mislukoorzaak.TIMEOUT, volgendePoging = later)

        assertEquals(Mislukoorzaak.TIMEOUT, entity.laatsteOorzaak)
        assertEquals(null, entity.laatsteHttpStatus)

        entity.markeerMislukt("weer", Mislukoorzaak.HTTP_FOUT, volgendePoging = later, httpStatus = 503)
        entity.markeerGeslaagd(later)

        assertEquals(null, entity.laatsteOorzaak)
        assertEquals(null, entity.laatsteHttpStatus)
    }
}
