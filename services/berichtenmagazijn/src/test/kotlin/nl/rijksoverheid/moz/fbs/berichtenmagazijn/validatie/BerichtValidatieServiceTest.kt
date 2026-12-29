package nl.rijksoverheid.moz.fbs.berichtenmagazijn.validatie

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import io.quarkus.vertx.http.runtime.CurrentVertxRequest
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.AanleverMeting
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.BijlageInvoer
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Identificatienummer
import nl.rijksoverheid.moz.fbs.kern.identificatie.IdentificatienummerType
import nl.rijksoverheid.moz.fbs.kern.identificatie.Kvk
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.kern.identificatie.Rsin
import nl.rijksoverheid.moz.fbs.common.profiel.DienstResponse
import nl.rijksoverheid.moz.fbs.common.profiel.IdentificatieResponse
import nl.rijksoverheid.moz.fbs.common.profiel.PartijRequest
import nl.rijksoverheid.moz.fbs.common.profiel.PartijResponse
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceClient
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceFoutException
import nl.rijksoverheid.moz.fbs.common.profiel.ScopeResponse
import nl.rijksoverheid.moz.fbs.common.profiel.ToestemmingGeweigerdException
import nl.rijksoverheid.moz.fbs.common.profiel.VoorkeurResponse
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant
import java.util.UUID

class BerichtValidatieServiceTest {

    private val profielServiceClient = mockk<ProfielServiceClient>()
    private val meting = AanleverMeting(SimpleMeterRegistry(), CurrentVertxRequest())
    private val service = BerichtValidatieService(profielServiceClient, meting)

    private val afzender = Oin("00000001003214345000")
    private val andereAfzender = Oin("00000001003214345999")
    private val ontvangerBsn: Identificatienummer = Bsn("999993653")
    private val ontvangerRsin: Identificatienummer = Rsin("002564440")
    private val ontvangerKvk: Identificatienummer = Kvk("12345678")
    private val ontvangerOin: Identificatienummer =
        Identificatienummer.of(IdentificatienummerType.OIN, "00000001003214345001")

    private fun maakBericht(ontvanger: Identificatienummer = ontvangerBsn): Bericht {
        val nu = Instant.now()
        return Bericht(
            berichtId = UUID.randomUUID(),
            afzender = afzender,
            ontvanger = ontvanger,
            onderwerp = "Voorlopige aanslag",
            inhoud = "Inhoud",
            tijdstipOntvangst = nu,
            publicatietijdstip = nu,
        )
    }

    private fun pdfBijlage(naam: String = "doc.pdf"): BijlageInvoer =
        BijlageInvoer(naam = naam, mimeType = "application/pdf", content = byteArrayOf(1, 2, 3))

    /** Profiel met een actieve OntvangViaBerichtenbox-voorkeur voor [afzenderOin]. */
    private fun profielMetAbonnement(
        afzenderOin: String = afzender.waarde,
        waarde: String = "true",
    ): PartijResponse = PartijResponse(
        voorkeuren = listOf(
            VoorkeurResponse(
                voorkeurType = "OntvangViaBerichtenbox",
                waarde = waarde,
                scopes = listOf(
                    ScopeResponse(
                        partij = IdentificatieResponse(
                            identificatieType = "OIN",
                            identificatieNummer = afzenderOin,
                        ),
                    ),
                ),
            ),
        ),
    )

    // === MIME-validatie ===

    @Test
    fun `valideer PDF bijlage met actieve voorkeur gooit geen exception`() {
        every { profielServiceClient.getPartij(any()) } returns profielMetAbonnement()

        assertDoesNotThrow {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    // `mimeType` is vrije tekst van de aanleveraar, en de melding gaat naar de log en de client.
    @ParameterizedTest
    @ValueSource(strings = ["image/png", "Jan de Vries, 999993653", "x\r\ny"])
    fun `valideer niet-PDF bijlage noemt het verwachte type, niet het opgegeven`(mimeType: String) {
        val nietPdf = BijlageInvoer(naam = "plaatje.png", mimeType = mimeType, content = byteArrayOf(1))

        val ex = assertThrows(DomainValidationException::class.java) {
            service.valideer(maakBericht(), listOf(nietPdf))
        }
        assertEquals("Bijlage mimeType moet application/pdf zijn", ex.message)
    }

    @Test
    fun `valideer faalt op eerste niet-PDF bijlage bij gemengde lijst`() {
        val bijlagen = listOf(
            pdfBijlage("ok.pdf"),
            BijlageInvoer(naam = "doc.docx", mimeType = "application/msword", content = byteArrayOf(1)),
            pdfBijlage("ook-ok.pdf"),
        )

        assertThrows(DomainValidationException::class.java) {
            service.valideer(maakBericht(), bijlagen)
        }
    }

    @Test
    fun `valideer controleert MIME-type vóór profielservice (fail-fast bij PNG zonder REST-call)`() {
        val nietPdf = BijlageInvoer(naam = "x.png", mimeType = "image/png", content = byteArrayOf(1))

        assertThrows(DomainValidationException::class.java) {
            service.valideer(maakBericht(), listOf(nietPdf))
        }
        verify { profielServiceClient wasNot Called }
    }

    @Test
    fun `MIME-type-check is case-sensitive — APPLICATION_PDF in hoofdletters wordt afgekeurd`() {
        val hoofdletters = BijlageInvoer(
            naam = "doc.pdf",
            mimeType = "APPLICATION/PDF",
            content = byteArrayOf(1),
        )

        assertThrows(DomainValidationException::class.java) {
            service.valideer(maakBericht(), listOf(hoofdletters))
        }
    }

    // === Abonnementscontrole — happy paths ===

    @Test
    fun `valideer BSN-ontvanger roept profielservice aan met type BSN`() {
        every { profielServiceClient.getPartij(PartijRequest("BSN", ontvangerBsn.waarde)) } returns profielMetAbonnement()

        service.valideer(maakBericht(ontvangerBsn), listOf(pdfBijlage()))

        verify(exactly = 1) { profielServiceClient.getPartij(PartijRequest("BSN", ontvangerBsn.waarde)) }
    }

    @Test
    fun `valideer RSIN-ontvanger roept profielservice aan met type RSIN`() {
        every { profielServiceClient.getPartij(PartijRequest("RSIN", ontvangerRsin.waarde)) } returns profielMetAbonnement()

        service.valideer(maakBericht(ontvangerRsin), listOf(pdfBijlage()))

        verify(exactly = 1) { profielServiceClient.getPartij(PartijRequest("RSIN", ontvangerRsin.waarde)) }
    }

    @Test
    fun `valideer KVK-ontvanger roept profielservice aan met type KVK`() {
        every { profielServiceClient.getPartij(PartijRequest("KVK", ontvangerKvk.waarde)) } returns profielMetAbonnement()

        service.valideer(maakBericht(ontvangerKvk), listOf(pdfBijlage()))

        verify(exactly = 1) { profielServiceClient.getPartij(PartijRequest("KVK", ontvangerKvk.waarde)) }
    }

    @Test
    fun `valideer OIN-ontvanger (organisatie-naar-organisatie) roept profielservice NIET aan`() {
        assertDoesNotThrow {
            service.valideer(maakBericht(ontvangerOin), listOf(pdfBijlage()))
        }
        verify { profielServiceClient wasNot Called }
    }

    @Test
    fun `valideer accepteert waarde 'ja' (Nederlands) als actief`() {
        every { profielServiceClient.getPartij(any()) } returns
            profielMetAbonnement(waarde = "ja")

        assertDoesNotThrow {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer accepteert waarde 'TRUE' case-insensitive als actief`() {
        every { profielServiceClient.getPartij(any()) } returns
            profielMetAbonnement(waarde = "TRUE")

        assertDoesNotThrow {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    // === Abonnementscontrole — geweigerd ===

    @Test
    fun `valideer gooit Geweigerd als partij geen voorkeuren heeft`() {
        every { profielServiceClient.getPartij(any()) } returns PartijResponse()

        assertThrows(ToestemmingGeweigerdException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer gooit Geweigerd als voorkeur scope naar andere afzender wijst`() {
        every { profielServiceClient.getPartij(any()) } returns
            profielMetAbonnement(afzenderOin = andereAfzender.waarde)

        assertThrows(ToestemmingGeweigerdException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer gooit Geweigerd als voorkeur geen enkele scope heeft`() {
        every { profielServiceClient.getPartij(any()) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(voorkeurType = "OntvangViaBerichtenbox", waarde = "true", scopes = emptyList()),
            ),
        )

        assertThrows(ToestemmingGeweigerdException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer gooit Geweigerd als voorkeur waarde 'false' is`() {
        every { profielServiceClient.getPartij(any()) } returns
            profielMetAbonnement(waarde = "false")

        assertThrows(ToestemmingGeweigerdException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer gooit Geweigerd als waarde null is`() {
        every { profielServiceClient.getPartij(any()) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox",
                    waarde = null,
                    scopes = listOf(
                        ScopeResponse(partij = IdentificatieResponse("OIN", afzender.waarde)),
                    ),
                ),
            ),
        )

        assertThrows(ToestemmingGeweigerdException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer gooit Geweigerd als alleen andere voorkeur-typen aanwezig zijn`() {
        // Partij heeft WebsiteTaal-voorkeur maar geen OntvangViaBerichtenbox.
        every { profielServiceClient.getPartij(any()) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "WebsiteTaal",
                    waarde = "nl",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("OIN", afzender.waarde))),
                ),
            ),
        )

        assertThrows(ToestemmingGeweigerdException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer accepteert wanneer meerdere scopes aanwezig zijn en één matcht`() {
        every { profielServiceClient.getPartij(any()) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox",
                    waarde = "true",
                    scopes = listOf(
                        ScopeResponse(partij = IdentificatieResponse("OIN", andereAfzender.waarde)),
                        ScopeResponse(partij = IdentificatieResponse("OIN", afzender.waarde)),
                    ),
                ),
            ),
        )

        assertDoesNotThrow {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer negeert scope zonder partij (bv alleen-dienst-scope)`() {
        // Een scope met alleen `dienst` en geen `partij` mag de afzender-check niet bedienen,
        // anders zou een willekeurige dienst onbedoeld als toestemming gelden.
        every { profielServiceClient.getPartij(any()) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox",
                    waarde = "true",
                    scopes = listOf(
                        ScopeResponse(partij = null, dienst = DienstResponse(id = 42, beschrijving = "X")),
                    ),
                ),
            ),
        )

        assertThrows(ToestemmingGeweigerdException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer gooit Geweigerd bij het partij-niet-gevonden-antwoord (fail-closed)`() {
        every { profielServiceClient.getPartij(any()) } throws
            profiel404("""{"type":"about:blank","title":"Partij niet gevonden","status":404}""")

        assertThrows(ToestemmingGeweigerdException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer meldt een 404 zonder herkenbaar antwoord als storing en niet als weigering`() {
        // Een verschoven pad of een gateway ertussen geeft een kale 404. Als weigering
        // gelezen krijgt de aanleveraar een definitief klinkend toestemmingsoordeel op wat
        // een storing is — en die weigering wordt niet opnieuw geprobeerd.
        every { profielServiceClient.getPartij(any()) } throws profiel404(body = null, melding = "geen profiel voor 999993653")

        val (ex, log) = Logvanger().use { vanger ->
            assertThrows(ProfielServiceFoutException::class.java) {
                service.valideer(maakBericht(), listOf(pdfBijlage()))
            } to vanger.tekst()
        }

        assertTrue("behandeld als storing" in log, log)
        herkenbareDelen("999993653").forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertEquals(404, ex.httpStatus)
    }

    @Test
    fun `valideer meldt een 404 van een ander niet-gevonden-geval als storing`() {
        every { profielServiceClient.getPartij(any()) } throws
            profiel404("""{"type":"about:blank","title":"Voorkeur niet gevonden","status":404}""")

        assertThrows(ProfielServiceFoutException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    /** 404-respons van de Profiel-service met [body] als problem+json. */
    private fun profiel404(body: String?, melding: String = "HTTP 404 Not Found"): WebApplicationException {
        val response = mockk<Response>()

        every { response.status } returns 404
        // WebApplicationException leest statusInfo bij het opbouwen van zijn message.
        every { response.statusInfo } returns Response.Status.NOT_FOUND
        every { response.readEntity(String::class.java) } returns body

        return WebApplicationException(melding, response)
    }

    @Test
    fun `valideer laat andere HTTP-fouten doorvloeien (geen swallow)`() {
        // Een 5xx is een infrastructuurfout — die moet de circuit breaker triggeren,
        // niet stilzwijgend als toestemmings-weigering worden behandeld.
        every { profielServiceClient.getPartij(any()) } throws RuntimeException("upstream down")

        assertThrows(RuntimeException::class.java) {
            service.valideer(maakBericht(), listOf(pdfBijlage()))
        }
    }

    @Test
    fun `valideer met lege bijlagenlijst en actief abonnement gooit geen exception`() {
        every { profielServiceClient.getPartij(any()) } returns profielMetAbonnement()

        assertDoesNotThrow {
            service.valideer(maakBericht(), emptyList())
        }
    }
}
