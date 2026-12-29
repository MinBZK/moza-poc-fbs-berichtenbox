package nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import jakarta.ws.rs.WebApplicationException
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekContext
import nl.rijksoverheid.moz.fbs.berichtensessiecache.Sessiecache
import nl.rijksoverheid.moz.fbs.berichtensessiecache.SessiecacheException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Bericht
import nl.rijksoverheid.moz.fbs.kern.identificatie.Identificatienummer
import nl.rijksoverheid.moz.fbs.kern.identificatie.IdentificatienummerType
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class AanmeldServiceTest {

    private val sessiecache = mockk<Sessiecache>()
    private val dedup = mockk<AanmeldDeduplicatie>()
    private val index = mockk<AfzenderMagazijnIndex>()
    private val logboek = mockk<LogboekContext>(relaxed = true)
    private val service = AanmeldService(sessiecache, dedup, index, logboek, mockk(relaxed = true))

    private val afzender = "00000001003214345000"
    private val ontvangerBsn = "999990019"
    private val ontvanger = Identificatienummer.of(IdentificatienummerType.BSN, ontvangerBsn)
    private val berichtId = UUID.randomUUID()

    @BeforeEach
    fun setup() {
        every { dedup.eerstgezien(afzender, any()) } returns true
        every { dedup.verwijder(afzender, any()) } just Runs
        every { index.magazijnVoor(Oin(afzender)) } returns AfzenderMagazijnIndex.BronMagazijn(Oin(afzender), "Magazijn A")
    }

    private fun event(
        id: String = "evt-1",
        source: String = "urn:nld:oin:$afzender:systeem:fbs-magazijn",
        specversion: String = "1.0",
        type: String = "nl.rijksoverheid.fbs.bericht.gepubliceerd",
        data: AangemeldBerichtData? = data(),
    ) = AangemeldCloudEvent(id, source, specversion, type, berichtId.toString(), Instant.now(), "application/json", null, data)

    private fun data(
        afzenderOin: String = afzender,
        ontvanger: AangemeldOntvanger? = AangemeldOntvanger("BSN", ontvangerBsn),
        onderwerp: String? = "Onderwerp",
    ) = AangemeldBerichtData(berichtId, afzenderOin, ontvanger, onderwerp, Instant.now(), Instant.now())

    @Test
    fun `happy path schrijft bericht met afgeleid magazijnId en geen bijlagen`() {
        val slot = slot<Bericht>()
        every { sessiecache.schrijfBericht(ontvanger, capture(slot)) } answers { slot.captured }

        service.verwerk(event())

        verify(exactly = 1) { sessiecache.schrijfBericht(ontvanger, any()) }
        // 1:1 OIN↔magazijn: het magazijn-id is de afzender-OIN zelf.
        assertEquals(afzender, slot.captured.magazijnId)
        assertEquals(0, slot.captured.aantalBijlagen)
        assertEquals(afzender, slot.captured.afzender)
        assertEquals(ontvanger, slot.captured.ontvanger)
        assertEquals(berichtId, slot.captured.berichtId)
        verify { logboek.dataSubjectId = ontvangerBsn }
        // Marker behouden: bericht is echt geschreven.
        verify(exactly = 0) { dedup.verwijder(any(), any()) }
    }

    @Test
    fun `duplicaat wordt overgeslagen zonder schrijven`() {
        every { dedup.eerstgezien(afzender, "evt-1") } returns false

        service.verwerk(event())

        verify(exactly = 0) { sessiecache.schrijfBericht(ontvanger, any()) }
    }

    @Test
    fun `geen opgehaalde lijst wordt geaccepteerd-maar-overgeslagen`() {
        every { sessiecache.schrijfBericht(ontvanger, any()) } throws
            SessiecacheException.GeenLijstInCache("geen sessie")

        // Geen exception: webhook geeft 202.
        service.verwerk(event())

        // Niets geschreven → marker vrijgeven (geen 24u-marker voor no-ops).
        verify(exactly = 1) { dedup.verwijder(afzender, "evt-1") }
    }

    @Test
    fun `cache onbereikbaar propageert 503 en rolt de marker terug`() {
        every { sessiecache.schrijfBericht(ontvanger, any()) } throws
            SessiecacheException.Onbereikbaar("cache down")

        val ex = assertThrows<WebApplicationException> { service.verwerk(event()) }

        assertEquals(503, ex.response.status)
        verify(exactly = 1) { dedup.verwijder(afzender, "evt-1") }
    }

    @Test
    fun `cache ongeldige-invoer propageert status-behoudend 400`() {
        // Een niet-GeenLijstInCache cache-fout op het aanmeld-pad gaat status-behoudend
        // door via naApiFout (geen 502-conversie): OngeldigeInvoer blijft 400.
        every { sessiecache.schrijfBericht(ontvanger, any()) } throws
            SessiecacheException.OngeldigeInvoer("bericht overschrijdt limiet")

        val ex = assertThrows<WebApplicationException> { service.verwerk(event()) }

        assertEquals(400, ex.response.status)
        verify(exactly = 1) { dedup.verwijder(afzender, "evt-1") }
    }

    @Test
    fun `dedup-store onbereikbaar (503) propageert zonder schrijven`() {
        every { dedup.eerstgezien(afzender, "evt-1") } throws WebApplicationException("redis down", 503)

        val ex = assertThrows<WebApplicationException> { service.verwerk(event()) }

        assertEquals(503, ex.response.status)
        verify(exactly = 0) { sessiecache.schrijfBericht(ontvanger, any()) }
    }

    @Test
    fun `onbekende bron-OIN geeft 400`() {
        every { index.magazijnVoor(Oin(afzender)) } returns null

        val ex = assertThrows<WebApplicationException> { service.verwerk(event()) }

        assertEquals(400, ex.response.status)
        verify(exactly = 0) { sessiecache.schrijfBericht(ontvanger, any()) }
    }

    @Test
    fun `ongeldig afzender-OIN geeft 400`() {
        val ex = assertThrows<WebApplicationException> {
            service.verwerk(event(data = data(afzenderOin = "geen-oin")))
        }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `onbekend ontvanger-type geeft 400`() {
        val ex = assertThrows<WebApplicationException> {
            service.verwerk(event(data = data(ontvanger = AangemeldOntvanger("XXX", ontvangerBsn))))
        }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `ongeldige ontvanger-waarde (elfproef) geeft 400`() {
        val ex = assertThrows<WebApplicationException> {
            service.verwerk(event(data = data(ontvanger = AangemeldOntvanger("BSN", "123456789"))))
        }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `ontbrekende ontvanger geeft 400`() {
        val ex = assertThrows<WebApplicationException> {
            service.verwerk(event(data = data(ontvanger = null)))
        }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `lege ontvanger-waarde geeft 400`() {
        val ex = assertThrows<WebApplicationException> {
            service.verwerk(event(data = data(ontvanger = AangemeldOntvanger("BSN", ""))))
        }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `verkeerde specversion geeft 400 zonder dedup`() {
        val ex = assertThrows<WebApplicationException> { service.verwerk(event(specversion = "0.3")) }

        assertEquals(400, ex.response.status)
        verify(exactly = 0) { dedup.eerstgezien(any(), any()) }
    }

    @Test
    fun `source buiten urn nld geeft 400`() {
        val ex = assertThrows<WebApplicationException> {
            service.verwerk(event(source = "https://evil.example/source"))
        }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `onverwacht event-type geeft 400`() {
        val ex = assertThrows<WebApplicationException> {
            service.verwerk(event(type = "nl.rijksoverheid.fbs.bericht.verwijderd"))
        }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `ontbrekende data geeft 400`() {
        val ex = assertThrows<WebApplicationException> { service.verwerk(event(data = null)) }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `ontbrekend verplicht data-veld geeft 400`() {
        val ex = assertThrows<WebApplicationException> {
            service.verwerk(event(data = data(onderwerp = null)))
        }

        assertEquals(400, ex.response.status)
    }

    @Test
    fun `lege id geeft 400`() {
        val ex = assertThrows<WebApplicationException> { service.verwerk(event(id = "")) }

        assertEquals(400, ex.response.status)
    }
}
