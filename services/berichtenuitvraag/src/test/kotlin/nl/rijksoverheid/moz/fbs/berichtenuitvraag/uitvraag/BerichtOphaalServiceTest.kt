package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.netty.handler.codec.PrematureChannelClosureException
import jakarta.ws.rs.NotFoundException
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.berichtensessiecache.Sessiecache
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Bericht
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.BijlageSamenvatting
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.testhulp.ongeldigeHttp
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID

class BerichtOphaalServiceTest {

    private val sessiecache: Sessiecache = mockk()
    private val ontvangerId = nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn("999990019")
    private val magazijn: MagazijnClient = mockk()
    private val router: MagazijnRouter = mockk {
        every { forMagazijn(any()) } returns magazijn
        every { voorBijlagen(any()) } returns magazijn
    }
    private val afzendernamen: Afzendernamen = mockk {
        every { naamVoor(any<Bericht>()) } returns "Magazijn A"
    }
    private val service = BerichtOphaalService(sessiecache, router, afzendernamen)

    private fun domeinBericht(
        berichtId: UUID,
        magazijnId: String = "magazijn-a",
        bijlagen: List<BijlageSamenvatting> = emptyList(),
    ) = Bericht(
        berichtId = berichtId,
        afzender = "00000001003214345000",
        afzenderNaam = "Magazijn A",
        ontvanger = Bsn("999990019"),
        onderwerp = "X",
        publicatietijdstip = java.time.Instant.parse("2026-05-26T10:00:00Z"),
        magazijnId = magazijnId,
        aantalBijlagen = bijlagen.size,
        bijlagen = bijlagen,
    )

    private fun stubBerichtLookup(
        berichtId: UUID,
        magazijnId: String = "magazijn-a",
        bijlagen: List<BijlageSamenvatting> = emptyList(),
    ) {
        every { sessiecache.bericht(ontvangerId, magazijnId, berichtId) } returns domeinBericht(berichtId, magazijnId, bijlagen)
    }

    private fun stubBijlageResponse(berichtId: UUID, bijlageId: UUID, bytes: ByteArray, mimeType: String = "application/pdf") {
        val mockResp = mockk<Response> {
            every { status } returns 200
            every { readEntity(InputStream::class.java) } returns ByteArrayInputStream(bytes)
            every { getHeaderString("Content-Type") } returns mimeType
            every { close() } returns Unit
        }

        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp
    }

    private fun stubInhoud(berichtId: UUID, inhoud: String = "Inhoud") {
        every { magazijn.bericht("BSN:999990019", berichtId) } returns MagazijnBerichtInhoud(inhoud)
    }

    @Test
    fun `haalBericht mapt het domein-bericht naar het api-model en haalt de tekst bij het magazijn`() {
        val id = UUID.randomUUID()
        stubBerichtLookup(id)
        stubInhoud(id, "Tekst uit het magazijn")

        val result = service.haalBericht("BSN:999990019", "magazijn-a", id)

        assertEquals(id, result.berichtId)
        assertEquals("magazijn-a", result.magazijnId)
        assertEquals("Tekst uit het magazijn", result.inhoud)
        assertEquals("/api/v1/berichten/$id?magazijnId=magazijn-a", result.links.self.href)
    }

    @Test
    fun `haalBericht routeert naar het magazijn waaronder de cache het bericht kent`() {
        val id = UUID.randomUUID()
        stubBerichtLookup(id, magazijnId = "magazijn-b")
        stubInhoud(id)

        service.haalBericht("BSN:999990019", "magazijn-b", id)

        verify { router.forMagazijn("magazijn-b") }
        verify(exactly = 0) { router.voorBijlagen(any()) }
    }

    @Test
    fun `haalBericht met een magazijn waaronder het nummer niet staat geeft 404 zonder magazijn-aanroep`() {
        val id = UUID.randomUUID()
        stubBerichtLookup(id, magazijnId = "magazijn-a")
        every { sessiecache.bericht(ontvangerId, "magazijn-b", id) } returns null

        val fout = assertThrows(FbsFoutException::class.java) { service.haalBericht("BSN:999990019", "magazijn-b", id) }

        assertEquals(404, fout.response.status)
        verify(exactly = 0) { router.forMagazijn(any()) }
    }

    @Test
    fun `haalBericht geeft 404 met het kenmerk bericht-onbekend wanneer de cache het bericht niet kent`() {
        val id = UUID.randomUUID()
        every { sessiecache.bericht(ontvangerId, "magazijn-a", id) } returns null

        val fout = assertThrows(FbsFoutException::class.java) {
            service.haalBericht("BSN:999990019", "magazijn-a", id)
        }

        assertEquals(404, fout.response.status)
        assertEquals(Foutcode.BERICHT_ONBEKEND, fout.foutcode)
        // Kent de cache het bericht niet, dan hoort het magazijn niet bevraagd te worden: dat is
        // nutteloos verkeer, en het antwoord zou verklappen of het bericht van iemand anders is.
        verify(exactly = 0) { magazijn.bericht(any(), any()) }
    }

    @Test
    fun `haalBericht propageert een 404 van het magazijn`() {
        // Het bericht is bij de bron verdwenen tussen het vullen van de cache en het openen:
        // dat is niet-gevonden, geen storing.
        val id = UUID.randomUUID()
        stubBerichtLookup(id)
        every { magazijn.bericht("BSN:999990019", id) } throws NotFoundException("weg bij de bron")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBericht("BSN:999990019", "magazijn-a", id)
        }

        assertEquals(404, ex.response.status)
    }

    @Test
    fun `haalBericht mapt een magazijn-5xx naar 502`() {
        val id = UUID.randomUUID()
        stubBerichtLookup(id)
        every { magazijn.bericht("BSN:999990019", id) } throws
            WebApplicationException("magazijn stuk", Response.Status.INTERNAL_SERVER_ERROR)

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBericht("BSN:999990019", "magazijn-a", id)
        }

        assertEquals(502, ex.response.status)
    }

    @Test
    fun `haalBericht mapt een transport-fout naar 502`() {
        val id = UUID.randomUUID()
        stubBerichtLookup(id)
        every { magazijn.bericht("BSN:999990019", id) } throws ProcessingException("magazijn onbereikbaar")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBericht("BSN:999990019", "magazijn-a", id)
        }

        assertEquals(502, ex.response.status)
    }

    @Test
    fun `haalBijlage geeft 404 met het kenmerk bericht-onbekend wanneer de cache het bericht niet kent`() {
        val id = UUID.randomUUID()
        every { sessiecache.bericht(ontvangerId, "magazijn-a", id) } returns null

        val fout = assertThrows(FbsFoutException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", id, UUID.randomUUID())
        }

        assertEquals(404, fout.response.status)
        assertEquals(Foutcode.BERICHT_ONBEKEND, fout.foutcode)
    }

    @Test
    fun `haalBijlage retourneert mimeType en bytes uit magazijn-response`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val bytes = byteArrayOf(1, 2, 3, 4, 5)
        val mockResp = mockk<Response> {
            every { status } returns 200
            every { readEntity(InputStream::class.java) } returns ByteArrayInputStream(bytes)
            every { getHeaderString("Content-Type") } returns "application/pdf"
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val bijlage = service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)

        assertEquals("application/pdf", bijlage.mimeType)
        assertArrayEquals(bytes, bijlage.bytes())
    }

    @Test
    fun `haalBijlage pakt de bestandsnaam bij de juiste bijlage uit het bericht`() {
        val berichtId = UUID.randomUUID()
        val eerste = UUID.randomUUID()
        val gevraagde = UUID.randomUUID()
        stubBerichtLookup(
            berichtId,
            bijlagen = listOf(
                BijlageSamenvatting(eerste, "eerste.pdf"),
                BijlageSamenvatting(gevraagde, "aanslag 2026.pdf"),
            ),
        )
        stubBijlageResponse(berichtId, gevraagde, byteArrayOf(1))

        val bijlage = service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, gevraagde)

        assertEquals("aanslag 2026.pdf", bijlage.bestandsnaam)
    }

    @Test
    fun `haalBijlage levert de bytes zonder naam als de cache de bijlage niet kent`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        stubBerichtLookup(berichtId, bijlagen = listOf(BijlageSamenvatting(UUID.randomUUID(), "andere.pdf")))
        stubBijlageResponse(berichtId, bijlageId, byteArrayOf(1))

        val bijlage = service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)

        assertEquals(null, bijlage.bestandsnaam)
        assertArrayEquals(byteArrayOf(1), bijlage.bytes())
    }

    @Test
    fun `haalBijlage pakt bij een dubbele bijlageId de eerste naam`() {
        // Twee entries met hetzelfde id hoort niet te kunnen, maar de cache dwingt het niet af.
        // Dan is één vaste keuze beter dan een willekeurige: de eerste, zoals hij binnenkwam.
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        stubBerichtLookup(
            berichtId,
            bijlagen = listOf(
                BijlageSamenvatting(bijlageId, "eerste.pdf"),
                BijlageSamenvatting(bijlageId, "tweede.pdf"),
            ),
        )
        stubBijlageResponse(berichtId, bijlageId, byteArrayOf(1))

        assertEquals("eerste.pdf", service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId).bestandsnaam)
    }

    @Test
    fun `haalBijlage levert geen naam als het bericht geen bijlagen in de cache heeft`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        stubBerichtLookup(berichtId)
        stubBijlageResponse(berichtId, bijlageId, byteArrayOf(1))

        assertEquals(null, service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId).bestandsnaam)
    }

    @Test
    fun `haalBijlage geeft raw Content-Type ook door als het ongeldig is (filter handelt fallback af)`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val bytes = byteArrayOf(1, 2, 3)
        val mockResp = mockk<Response> {
            every { status } returns 200
            every { readEntity(InputStream::class.java) } returns ByteArrayInputStream(bytes)
            every { getHeaderString("Content-Type") } returns "not-a-mime-type"
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val bijlage = service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)

        // Service zélf valideert niet; raw value doorgeven aan filter.
        assertEquals("not-a-mime-type", bijlage.mimeType)
    }

    @Test
    fun `haalBijlage mapt magazijn-5xx naar 502`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val mockResp = mockk<Response> {
            every { status } returns 503
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }
        assertEquals(502, ex.response.status)
    }

    @Test
    fun `haalBijlage propageert magazijn-404 als NotFound`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val mockResp = mockk<Response> {
            every { status } returns 404
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val fout = assertThrows(FbsFoutException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(404, fout.response.status)
        assertEquals(Foutcode.BERICHT_ONBEKEND, fout.foutcode)
    }

    @Test
    fun `haalBijlage propageert magazijn-403 als Forbidden`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val mockResp = mockk<Response> {
            every { status } returns 403
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val fout = assertThrows(FbsFoutException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(403, fout.response.status)
        assertEquals(Foutcode.GEEN_TOEGANG, fout.foutcode)
    }

    @Test
    fun `haalBijlage propageert magazijn-401 met status 401`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val mockResp = mockk<Response> {
            every { status } returns 401
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(401, ex.response.status)
    }

    @Test
    fun `haalBijlage behoudt magazijn-4xx-status die geen 401-403-404 is`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val mockResp = mockk<Response> {
            every { status } returns 422
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(422, ex.response.status)
    }

    @Test
    fun `haalBijlage mapt magazijn-transportfout naar 502`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } throws ProcessingException("connect timeout")

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(502, ex.response.status)
    }

    @Test
    fun `een magazijn dat tijdens de headers wegvalt of ongeldige HTTP stuurt geeft 502, bij de tekst en bij een bijlage`() {
        listOf(PrematureChannelClosureException("weg"), ongeldigeHttp()).forEach { fout ->
            val berichtId = UUID.randomUUID()
            val bijlageId = UUID.randomUUID()
            stubBerichtLookup(berichtId)
            every { magazijn.bericht("BSN:999990019", berichtId) } throws fout
            every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } throws fout

            val fouten = listOf(
                assertThrows(WebApplicationException::class.java) { service.haalBericht("BSN:999990019", "magazijn-a", berichtId) },
                assertThrows(WebApplicationException::class.java) { service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId) },
            )

            assertEquals(listOf(502, 502), fouten.map { it.response.status }, "$fout")
        }
    }

    @Test
    fun `een eigen fout bij het ophalen van een bijlage wordt geen 502`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } throws IllegalStateException("Client is closed")

        assertThrows(IllegalStateException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }
    }

    @Test
    fun `haalBijlage mapt ontbrekend Content-Type naar 502`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val mockResp = mockk<Response> {
            every { status } returns 200
            every { getHeaderString("Content-Type") } returns null
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }
        assertEquals(502, ex.response.status)
    }

    @Test
    fun `haalBijlage mapt body-read-fout (afgekapte stream) naar 502`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val mockResp = mockk<Response> {
            every { status } returns 200
            every { getHeaderString("Content-Type") } returns "application/pdf"
            every { readEntity(InputStream::class.java) } throws ProcessingException("stream afgekapt")
            every { close() } returns Unit
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        // Een fout tijdens het lezen van de body ná een geldige 200 is een upstream-
        // storing → 502, niet een 500 via de UncaughtExceptionMapper.
        assertEquals(502, ex.response.status)
        verify { mockResp.close() }
    }

    // De Quarkus REST-client kan bij een upstream-fout zélf een WebApplicationException
    // gooien i.p.v. een Response met fout-status terug te geven. Die catch-tak (incl. het
    // sluiten van de upstream-response tegen connectie-lek) wordt door bovenstaande
    // Response-gebaseerde tests niet geraakt; de twee tests hieronder dekken hem expliciet.
    @Test
    fun `haalBijlage mapt door REST-client geworpen WAE (5xx) naar 502 en sluit de upstream-response`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val upstreamResp = mockk<Response>(relaxed = true) {
            every { status } returns 503
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } throws WebApplicationException("upstream kapot", upstreamResp)

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(502, ex.response.status)
        verify { upstreamResp.close() }
    }

    @Test
    fun `haalBijlage mapt door REST-client geworpen WAE zonder response (transport-fout) naar 502`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val waeZonderResponse = mockk<WebApplicationException>(relaxed = true) {
            every { response } returns null
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } throws waeZonderResponse

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(502, ex.response.status)
    }

    // De twee close()-failure-takken zijn pure defensieve logging (connectie-pool-lek-
    // diagnose): een falende close mag de echte response/fout niet maskeren. Ze hebben
    // geen invloed op status of body, maar onderstaande tests pinnen dat gedrag zodat een
    // toekomstige refactor de runCatching-guard niet stilletjes weghaalt.
    @Test
    fun `haalBijlage retourneert normaal ook als response-close faalt (finally-tak)`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val bytes = byteArrayOf(9, 8, 7)
        val mockResp = mockk<Response> {
            every { status } returns 200
            every { readEntity(InputStream::class.java) } returns ByteArrayInputStream(bytes)
            every { getHeaderString("Content-Type") } returns "application/pdf"
            every { close() } throws RuntimeException("pool-close kapot")
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns mockResp

        val bijlage = service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)

        // Falende close mag de geslaagde read niet kapotmaken: bytes komen normaal terug.
        assertEquals("application/pdf", bijlage.mimeType)
        assertArrayEquals(bytes, bijlage.bytes())
        verify { mockResp.close() }
    }

    @Test
    fun `haalBijlage mapt WAE (5xx) naar 502 ook als het sluiten van de upstream-response faalt`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val upstreamResp = mockk<Response>(relaxed = true) {
            every { status } returns 503
            every { close() } throws RuntimeException("close kapot")
        }
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } throws WebApplicationException("upstream kapot", upstreamResp)

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        // Een falende close mag de echte 502-mapping niet overschaduwen.
        assertEquals(502, ex.response.status)
        verify { upstreamResp.close() }
    }

    private fun streamendeResponse(inhoud: InputStream, contentLength: String?) = mockk<Response> {
        every { status } returns 200
        every { getHeaderString("Content-Type") } returns "application/pdf"
        every { getHeaderString("Content-Length") } returns contentLength
        every { readEntity(InputStream::class.java) } returns inhoud
        every { close() } returns Unit
    }

    // De grens van het begin: eronder is alles al gelezen en de response dicht; erop en erboven
    // blijft hij open voor de rest. Precies op de grens weet de service nog niet dat het einde er
    // is, dus die streamt — met een lege rest.
    @ParameterizedTest
    @ValueSource(ints = [0, 1, BijlageInhoud.BEGIN_BYTES - 1])
    fun `een bijlage die in het begin past, sluit de magazijn-response meteen en kent haar lengte`(grootte: Int) {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val bytes = ByteArray(grootte) { it.toByte() }
        val resp = streamendeResponse(ByteArrayInputStream(bytes), contentLength = null)
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns resp

        val bijlage = service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)

        verify(exactly = 1) { resp.close() }
        assertEquals(grootte.toLong(), bijlage.lengte)
        assertArrayEquals(bytes, bijlage.bytes())
    }

    @ParameterizedTest
    @ValueSource(ints = [BijlageInhoud.BEGIN_BYTES, BijlageInhoud.BEGIN_BYTES + 1, 3 * BijlageInhoud.BEGIN_BYTES])
    fun `een grotere bijlage houdt de magazijn-response open tot hij geschreven is`(grootte: Int) {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val bytes = ByteArray(grootte) { (it % 251).toByte() }
        val resp = streamendeResponse(ByteArrayInputStream(bytes), contentLength = grootte.toString())
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns resp

        val bijlage = service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)

        verify(exactly = 0) { resp.close() }
        assertEquals(grootte.toLong(), bijlage.lengte)
        assertArrayEquals(bytes, bijlage.bytes())
        verify(exactly = 1) { resp.close() }
    }

    @ParameterizedTest(name = "Content-Length [{0}] → {1}")
    @CsvSource(
        nullValues = ["NULL"],
        value = [
            "2000000, 2000000",
            "' 2000000 ', 2000000",
            "0, 0",
            "NULL, NULL",
            "'', NULL",
            "abc, NULL",
            "-1, NULL",
            "99999999999999999999, NULL",
        ],
    )
    fun `de lengte van een grotere bijlage komt uit een geldige Content-Length`(contentLength: String?, verwacht: Long?) {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        val resp = streamendeResponse(ByteArrayInputStream(ByteArray(BijlageInhoud.BEGIN_BYTES + 1)), contentLength)
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns resp

        val bijlage = service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)

        assertEquals(verwacht, bijlage.lengte)
        bijlage.sluitAlsOngeschreven()
    }

    // Een 3xx gaat niet als bijlage door: de client volgt geen redirects, dus de body is niet de
    // bijlage.
    @ParameterizedTest
    @ValueSource(ints = [199, 300, 301, 302, 304, 307])
    fun `een antwoord dat geen 2xx is, wordt geen bijlage`(status: Int) {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()

        val resp = mockk<Response>(relaxed = true) {
            every { this@mockk.status } returns status
            every { getHeaderString("Content-Type") } returns "text/html"
        }

        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns resp

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(502, ex.response.status)
        verify(exactly = 1) { resp.close() }
    }

    @Test
    fun `een bijlage gaat via de eigen client voor bijlagen`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        stubBerichtLookup(berichtId)
        stubBijlageResponse(berichtId, bijlageId, byteArrayOf(1))

        service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)

        verify(exactly = 1) { router.voorBijlagen("magazijn-a") }
        verify(exactly = 0) { router.forMagazijn(any()) }
    }

    @Test
    fun `een leesfout in het begin geeft een 502 en sluit de magazijn-response`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()

        val afgekapt = object : InputStream() {
            override fun read(): Int = throw java.io.IOException("verbinding verbroken")
        }

        val resp = streamendeResponse(afgekapt, contentLength = "100000")
        stubBerichtLookup(berichtId)
        every { magazijn.bijlage("BSN:999990019", berichtId, bijlageId) } returns resp

        val ex = assertThrows(WebApplicationException::class.java) {
            service.haalBijlage("BSN:999990019", "magazijn-a", berichtId, bijlageId)
        }

        assertEquals(502, ex.response.status)
        verify(exactly = 1) { resp.close() }
    }
}

/** De bytes zoals de afnemer ze krijgt. */
internal fun BijlageInhoud.bytes(): ByteArray = volledig ?: ByteArrayOutputStream().also { schrijfNaar(it) { false } }.toByteArray()
