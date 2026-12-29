package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import com.fasterxml.jackson.core.JsonParseException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.InternalServerErrorException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.berichtensessiecache.Sessiecache
import nl.rijksoverheid.moz.fbs.berichtensessiecache.SessiecacheException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Bericht
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Leesstatus
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.api.model.BerichtPatch
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.api.model.BerichtStatus
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant
import java.util.UUID

class BerichtBeheerServiceTest {

    private val sessiecache: Sessiecache = mockk(relaxed = true)
    private val magazijn: MagazijnClient = mockk(relaxed = true)
    private val router: MagazijnRouter = mockk {
        every { forMagazijn(any()) } returns magazijn
    }
    private val afzendernamen: Afzendernamen = mockk {
        every { naamVoor(any<Bericht>()) } returns "Magazijn A"
    }
    private val service = BerichtBeheerService(sessiecache, router, afzendernamen)

    private val id: UUID = UUID.randomUUID()
    private val ontvanger = "BSN:999990019"
    private val ontvangerId = Bsn("999990019")
    private val magazijnId = "magazijn-a"
    private val patch = BerichtPatch().apply { status = BerichtStatus.GELEZEN }
    private val bijgewerkt = Bericht(
        berichtId = id,
        afzender = "00000001003214345000",
        afzenderNaam = "Magazijn A",
        ontvanger = Bsn("999990019"),
        onderwerp = "X",
        publicatietijdstip = Instant.parse("2026-05-26T10:00:00Z"),
        magazijnId = "magazijn-a",
        aantalBijlagen = 0,
        status = Leesstatus.GELEZEN,
    )

    @Test
    fun `patch happy-path magazijn-eerst dan cache geeft bericht uit cache`() {
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, magazijnId, any(), any(), any()) } returns bijgewerkt

        val result = service.patch(ontvanger, id, magazijnId, patch)

        assertEquals(id, result.berichtId)
        verifyOrder {
            // Assert de gemapte patch (niet `any()`): borgt dat GELEZEN → gelezen=true
            // wordt vertaald; een geïnverteerde of weggevallen mapping faalt hier.
            magazijn.patchBericht(ontvanger, id, UitvraagDtoMapper.MagazijnPatch(gelezen = true, map = null))
            sessiecache.werkBerichtBij(ontvangerId, magazijnId, id, Leesstatus.GELEZEN, null)
        }
    }

    @Test
    fun `patch-respons draagt de afzendernaam van het bijgewerkte bericht`() {
        // De naam wordt opgezocht op het magazijnId van het bericht uit de cache, niet op de
        // magazijnId-queryparameter of het berichtId.
        every { afzendernamen.naamVoor(any<Bericht>()) } returns "Belastingdienst"
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, magazijnId, any(), any(), any()) } returns bijgewerkt

        val result = service.patch(ontvanger, id, magazijnId, patch)

        assertEquals("Belastingdienst", result.afzenderNaam)
    }

    @Test
    fun `patch ONGELEZEN mapt naar gelezen-false richting magazijn`() {
        val ongelezenPatch = BerichtPatch().apply { status = BerichtStatus.ONGELEZEN }
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, magazijnId, any(), any(), any()) } returns bijgewerkt

        service.patch(ontvanger, id, magazijnId, ongelezenPatch)

        verify { magazijn.patchBericht(ontvanger, id, UitvraagDtoMapper.MagazijnPatch(gelezen = false, map = null)) }
    }

    @Test
    fun `patch met lege patch geeft 400 zonder magazijn-write`() {
        // Spec: minProperties 1; afwijzen vóór de write zodat geen no-op het
        // magazijn raakt.
        val ex = assertThrows(WebApplicationException::class.java) {
            service.patch(ontvanger, id, magazijnId, BerichtPatch())
        }

        assertEquals(400, ex.response.status)
        verify(exactly = 0) { magazijn.patchBericht(any(), any(), any()) }
    }

    /** De lege string wist de map; hij moet ongewijzigd bij magazijn én cache aankomen. */
    @Test
    fun `patch met lege map haalt het bericht uit zijn map bij magazijn en cache`() {
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, magazijnId, any(), any(), any()) } returns bijgewerkt

        service.patch(ontvanger, id, magazijnId, BerichtPatch().apply { map = "" })

        verifyOrder {
            magazijn.patchBericht(ontvanger, id, UitvraagDtoMapper.MagazijnPatch(gelezen = null, map = ""))
            sessiecache.werkBerichtBij(ontvangerId, magazijnId, id, null, Sessiecache.MAP_WISSEN)
        }
    }

    @ParameterizedTest
    @ValueSource(strings = [" ", "   ", "\t", "\n "])
    fun `patch met een mapnaam van alleen witruimte geeft 400 zonder magazijn-write`(map: String) {
        val ex = assertThrows(WebApplicationException::class.java) {
            service.patch(ontvanger, id, magazijnId, BerichtPatch().apply { this.map = map })
        }

        assertEquals(400, ex.response.status)
        verify(exactly = 0) { magazijn.patchBericht(any(), any(), any()) }
    }

    @Test
    fun `patch magazijn-5xx normaliseert naar 502 en raakt cache niet aan`() {
        every { magazijn.patchBericht(any(), any(), any()) } throws InternalServerErrorException("magazijn-down")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.patch(ontvanger, id, magazijnId, patch)
        }

        assertEquals(Response.Status.BAD_GATEWAY.statusCode, ex.response.status)
        verify(exactly = 0) { sessiecache.werkBerichtBij(ontvangerId, any(), any(), any(), any()) }
    }

    @Test
    fun `patch cache-faal triggert invalidate en gooit 502`() {
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, magazijnId, any(), any(), any()) } throws SessiecacheException.Onbereikbaar("cache-down")
        every { sessiecache.verwijder(ontvangerId, magazijnId, any()) } returns Unit

        val ex = assertThrows(WebApplicationException::class.java) {
            service.patch(ontvanger, id, magazijnId, patch)
        }

        assertEquals(Response.Status.BAD_GATEWAY.statusCode, ex.response.status)
        verify { sessiecache.verwijder(ontvangerId, magazijnId, id) }
    }

    @Test
    fun `patch cache-faal en invalidate-faal gooit nog steeds 502`() {
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, magazijnId, any(), any(), any()) } throws SessiecacheException.Onbereikbaar("cache-down")
        every { sessiecache.verwijder(ontvangerId, magazijnId, any()) } throws SessiecacheException.Onbereikbaar("ook-down")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.patch(ontvanger, id, magazijnId, patch)
        }

        assertEquals(Response.Status.BAD_GATEWAY.statusCode, ex.response.status)
    }

    @Test
    fun `patch cache-miss geeft 404 zonder compensatie`() {
        // null = bericht niet (meer) in cache; magazijn-write was al door — 404 mét
        // desync-alert in de log, geen invalidate (er valt niets te invalideren).
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, magazijnId, any(), any(), any()) } returns null

        val fout = assertThrows(FbsFoutException::class.java) {
            service.patch(ontvanger, id, magazijnId, patch)
        }

        assertEquals(404, fout.response.status)
        assertEquals(Foutcode.BERICHT_ONBEKEND, fout.foutcode)
        verify(exactly = 0) { sessiecache.verwijder(ontvangerId, any(), any()) }
    }

    @Test
    fun `patch cache-niet-storing-fout propageert onveranderd zonder compensatie`() {
        // Een niet-storing cache-fout (OngeldigeInvoer → 400) ná een geslaagde magazijn-
        // write is een contract-bug, geen transport-storing: status-behoudend door, geen
        // invalidate (de cache-write is niet doorgegaan).
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, magazijnId, any(), any(), any()) } throws
            SessiecacheException.OngeldigeInvoer("cache-ongeldig")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.patch(ontvanger, id, magazijnId, patch)
        }

        assertEquals(Response.Status.BAD_REQUEST.statusCode, ex.response.status)
        verify(exactly = 0) { sessiecache.verwijder(ontvangerId, any(), any()) }
    }

    // Onder een onleesbare cache zit een Jackson-fout, en die citeert het bericht uit de cache.
    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `een cachefout na een geslaagde wijziging komt zonder zijn oorzaak in de log`(storing: Boolean) {
        val oorzaak = JsonParseException(null, "onleesbaar: 999990019")
        val fout = if (storing) {
            SessiecacheException.Onleesbaar("Cache-data niet leesbaar.", oorzaak)
        } else {
            SessiecacheException.OngeldigeInvoer("Bericht afgewezen.", oorzaak)
        }

        every { sessiecache.werkBerichtBij(any(), any(), any(), any(), any()) } throws fout
        every { sessiecache.verwijder(any(), any(), any()) } throws fout

        val log = Logvanger().use { vanger ->
            assertThrows(WebApplicationException::class.java) { service.patch(ontvanger, id, magazijnId, patch) }
            assertThrows(WebApplicationException::class.java) { service.verwijder(ontvanger, id, magazijnId) }

            // Per regel: een regel zonder spoor valt anders weg achter een die het wel heeft.
            listOfNotNull("cache-PATCH", "cache-DELETE", "compensatie-invalidate".takeIf { storing }).forEach { soort ->
                val regels = vanger.regels().filter { soort in it.message }

                assertTrue(regels.isNotEmpty(), "geen regel over $soort")
                regels.forEach { regel -> assertEquals(JsonParseException::class.java.name, regel.thrown?.cause?.message, regel.message) }
            }

            vanger.tekst()
        }

        herkenbareDelen("999990019").forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
    }

    @Test
    fun `verwijder happy-path doet beide deletes in volgorde`() {
        every { magazijn.verwijderBericht(any(), any()) } returns Unit
        every { sessiecache.verwijder(ontvangerId, magazijnId, any()) } returns Unit

        service.verwijder(ontvanger, id, magazijnId)

        verifyOrder {
            magazijn.verwijderBericht(ontvanger, id)
            sessiecache.verwijder(ontvangerId, magazijnId, id)
        }
    }

    @Test
    fun `verwijder magazijn-5xx normaliseert naar 502 en raakt cache niet aan`() {
        every { magazijn.verwijderBericht(any(), any()) } throws InternalServerErrorException("magazijn-down")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.verwijder(ontvanger, id, magazijnId)
        }

        assertEquals(Response.Status.BAD_GATEWAY.statusCode, ex.response.status)
        verify(exactly = 0) { sessiecache.verwijder(ontvangerId, any(), any()) }
    }

    @Test
    fun `verwijder cache-faal gooit 502 met compensatie-invalidate`() {
        every { magazijn.verwijderBericht(any(), any()) } returns Unit
        // Eerste call faalt, tweede (compensatie) slaagt.
        var aanroepen = 0
        every { sessiecache.verwijder(ontvangerId, magazijnId, any()) } answers {
            aanroepen++

            if (aanroepen == 1) throw SessiecacheException.Onbereikbaar("cache-down")
        }

        val ex = assertThrows(WebApplicationException::class.java) {
            service.verwijder(ontvanger, id, magazijnId)
        }

        assertEquals(Response.Status.BAD_GATEWAY.statusCode, ex.response.status)
        verify(exactly = 2) { sessiecache.verwijder(ontvangerId, magazijnId, id) }
    }

    @Test
    fun `verwijder cache-niet-storing-fout propageert zonder compensatie`() {
        every { magazijn.verwijderBericht(any(), any()) } returns Unit
        every { sessiecache.verwijder(ontvangerId, magazijnId, any()) } throws SessiecacheException.OngeldigeInvoer("cache-ongeldig")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.verwijder(ontvanger, id, magazijnId)
        }

        assertEquals(Response.Status.BAD_REQUEST.statusCode, ex.response.status)
        // Eén call (de write die de niet-storing-fout gaf); geen tweede compensatie-call.
        verify(exactly = 1) { sessiecache.verwijder(ontvangerId, magazijnId, id) }
    }

    @Test
    fun `verwijder cache-faal + compensatie-faal gooit 502`() {
        every { magazijn.verwijderBericht(any(), any()) } returns Unit
        every { sessiecache.verwijder(ontvangerId, magazijnId, any()) } throws SessiecacheException.Onbereikbaar("cache-down")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.verwijder(ontvanger, id, magazijnId)
        }

        assertEquals(Response.Status.BAD_GATEWAY.statusCode, ex.response.status)
        verify(exactly = 2) { sessiecache.verwijder(ontvangerId, magazijnId, id) }
    }

    @Test
    fun `patch magazijn-403 propageert 1-op-1 zonder 502 en zonder cache-call`() {
        // Autorisatie afgewezen door het magazijn (4xx) is geen transport-storing:
        // de status moet 1-op-1 naar de client, niet hergetypeerd naar 502, en de
        // cache mag niet aangeraakt worden (magazijn-write is niet doorgegaan).
        every { magazijn.patchBericht(any(), any(), any()) } throws ForbiddenException("magazijn-403")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.patch(ontvanger, id, magazijnId, patch)
        }

        assertEquals(Response.Status.FORBIDDEN.statusCode, ex.response.status)
        verify(exactly = 0) { sessiecache.werkBerichtBij(ontvangerId, any(), any(), any(), any()) }
    }

    @Test
    fun `verwijder magazijn-401 propageert 1-op-1 zonder 502 en zonder cache-call`() {
        every { magazijn.verwijderBericht(any(), any()) } throws
            WebApplicationException("magazijn-401", Response.Status.UNAUTHORIZED)

        val ex = assertThrows(WebApplicationException::class.java) {
            service.verwijder(ontvanger, id, magazijnId)
        }

        assertEquals(Response.Status.UNAUTHORIZED.statusCode, ex.response.status)
        verify(exactly = 0) { sessiecache.verwijder(ontvangerId, any(), any()) }
    }

    @Test
    fun `patch routeert via meegegeven magazijnId zonder cache-lookup`() {
        // De router krijgt exact de magazijnId-parameter; geen cache-lookup vooraf,
        // dus een verlopen/lege cache veroorzaakt geen 404 of 502 op de magazijn-write.
        every { magazijn.patchBericht(any(), any(), any()) } returns Unit
        every { sessiecache.werkBerichtBij(ontvangerId, "magazijn-X", id, any(), any()) } returns bijgewerkt

        service.patch(ontvanger, id, "magazijn-X", patch)

        verify { router.forMagazijn("magazijn-X") }
        verify(exactly = 0) { sessiecache.bericht(ontvangerId, any(), any()) }
    }

    @Test
    fun `verwijder routeert via meegegeven magazijnId zonder cache-lookup`() {
        every { magazijn.verwijderBericht(any(), any()) } returns Unit
        every { sessiecache.verwijder(ontvangerId, "magazijn-X", id) } returns Unit

        service.verwijder(ontvanger, id, "magazijn-X")

        verify { router.forMagazijn("magazijn-X") }
        verify(exactly = 0) { sessiecache.bericht(ontvangerId, any(), any()) }
    }
}
