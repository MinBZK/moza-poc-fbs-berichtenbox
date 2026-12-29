package nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.http.Fault
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.berichtensessiecache.Sessiecache
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.EventType
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnBevragingGeslaagd
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnBevragingMislukt
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnFoutStatus
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnBevragingVoltooid
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnEvent
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnStatus
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.OphalenFout
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.OphalenGereed
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Instant

/**
 * Contract-tests die magazijn-spec-conforme JSON-bodies tegen
 * [MagazijnBericht]/[MagazijnBerichtenResponse] gooien. Voorkomt een
 * regressie waarbij sessiecache NPE't op een veld dat magazijn's spec
 * wél als required markeert maar wat in een DTO non-null staat zonder
 * default. Eerdere whack-a-mole-fixes (bijlagen, publicatietijdstip)
 * zijn hier vastgeklikt.
 *
 * De stub-body bevat ALLEEN de required-velden uit `BerichtSamenvatting`
 * (geen optionele `status`, geen extra magazijn-only velden). Een
 * deserialisatie-fout hier betekent dat de DTO strenger is dan het contract.
 */
@QuarkusTest
@TestProfile(WireMockTestProfile::class)
@QuarkusTestResource(WireMockMagazijnResource::class)
class MagazijnContractIntegrationTest {

    private val ontvangerWaarde = "999993653"
    private val ontvanger = Bsn(ontvangerWaarde)

    @Inject
    lateinit var sessiecache: Sessiecache

    // Singleton circuit breaker leeft over @QuarkusTest-klassen (zelfde profiel) heen; reset
    // zodat een fout-injecterende test elders dit contract-pad niet met een open circuit raakt.
    @Inject
    internal lateinit var circuitBreaker: MagazijnCircuitBreaker

    private val objectMapper = ObjectMapper()
        .registerModule(JavaTimeModule())
        .registerModule(KotlinModule.Builder().build())

    @BeforeEach
    fun setUp() {
        WireMockMagazijnResource.serverA!!.resetAll()
        WireMockMagazijnResource.serverB!!.resetAll()
        circuitBreaker.herstelAlles()
    }

    @Test
    fun `minimale spec-conforme BerichtSamenvatting body deserialiseert zonder NPE`() {
        // Bevat exact alle required velden van magazijn-`BerichtSamenvatting`:
        // berichtId, afzender, ontvanger, onderwerp, tijdstipOntvangst,
        // publicatietijdstip, aantalBijlagen, bijlagen, _links. Status is bewust
        // weggelaten (optioneel) zodat we ook de nullable-tak testen.
        val json = """
            {
                "berichten": [
                    {
                        "berichtId": "a1b2c3d4-e5f6-7890-abcd-ef1234567890",
                        "afzender": "00000001234567890000",
                        "ontvanger": { "type": "BSN", "waarde": "$ontvangerWaarde" },
                        "onderwerp": "Minimaal bericht",
                        "tijdstipOntvangst": "2026-03-10T14:30:05Z",
                        "publicatietijdstip": "2026-03-10T14:30:00Z",
                        "aantalBijlagen": 0,
                        "bijlagen": [],
                        "_links": { "self": { "href": "/api/v1/berichten/a1b2c3d4-e5f6-7890-abcd-ef1234567890" } }
                    }
                ],
                "page": 0,
                "pageSize": 20,
                "totalElements": 1,
                "totalPages": 1,
                "_links": { "self": { "href": "/api/v1/berichten?page=0&pageSize=20" } }
            }
        """.trimIndent()

        val response = objectMapper.readValue(json, MagazijnBerichtenResponse::class.java)

        assertEquals(1, response.berichten.size)
        val bericht = response.berichten.single()
        assertEquals("00000001234567890000", bericht.afzender)
        assertEquals("BSN", bericht.ontvanger.type)
        assertEquals(ontvangerWaarde, bericht.ontvanger.waarde)
        assertEquals("Minimaal bericht", bericht.onderwerp)
        assertEquals(Instant.parse("2026-03-10T14:30:00Z"), bericht.publicatietijdstip)
        assertEquals(0, bericht.aantalBijlagen)
        assertTrue(bericht.bijlagen.isEmpty())
        assertEquals(null, bericht.status)
    }

    @ParameterizedTest
    @CsvSource("204,", "200, null")
    fun `een leeg antwoord is een inhoudsfout, en sluit het magazijn niet af voor anderen`(status: Int, body: String?) {
        val antwoord = aResponse().withStatus(status).withHeader("Content-Type", "application/json")
        body?.let(antwoord::withBody)
        WireMockMagazijnResource.serverA!!.stubFor(get(urlPathEqualTo("/api/v1/berichten")).willReturn(antwoord))

        // De drempel van het circuit is drie; de vierde ronde moet het magazijn dus nog bevragen.
        val (rondes, log) = Logvanger().use { vanger ->
            listOf("999993653", "999990019", "999991772", "999996915").map { ophaalEvents(Bsn(it)) } to vanger.tekst()
        }

        rondes.forEach { events ->
            assertTrue(events.any { it is MagazijnBevragingMislukt && it.fout == MagazijnFoutStatus.FOUT }, "$events")
        }

        WireMockMagazijnResource.serverA!!.verify(4, getRequestedFor(urlPathEqualTo("/api/v1/berichten")))
        assertTrue("gaf een leeg antwoord" in log, log)
        assertFalse("Onverwachte fout bij magazijn" in log, log)
    }

    @Test
    fun `berichttekst in een lijstantwoord belandt niet in het cache-domein`() {
        // Een magazijn dat de tekst tóch meestuurt (oude versie, eigen implementatie) mag
        // daarmee niet alsnog de centrale opslag vullen.
        val json = """
            {
                "berichtId": "c3d4e5f6-a7b8-9012-cdef-123456789012",
                "afzender": "00000001234567890000",
                "ontvanger": { "type": "BSN", "waarde": "$ontvangerWaarde" },
                "onderwerp": "Met tekst",
                "inhoud": "Deze tekst hoort nergens terecht te komen",
                "tijdstipOntvangst": "2026-03-10T14:30:05Z",
                "publicatietijdstip": "2026-03-10T14:30:00Z",
                "aantalBijlagen": 0,
                "bijlagen": [],
                "_links": { "self": { "href": "/api/v1/berichten/c3d4e5f6-a7b8-9012-cdef-123456789012" } }
            }
        """.trimIndent()

        val bericht = objectMapper.readValue(json, MagazijnBericht::class.java).toBericht("magazijn-a", "Magazijn A")

        assertFalse(
            objectMapper.writeValueAsString(bericht).contains("Deze tekst hoort nergens terecht te komen"),
        )
    }

    @Test
    fun `minimale BerichtSamenvatting met bijlagen en status deserialiseert volledig`() {
        // Volledige variant: status + bijlagen aanwezig. Bewaakt dat de optionele
        // velden óók nog correct binnenkomen en niet door @JsonIgnoreProperties
        // worden opgegeten.
        val json = """
            {
                "berichten": [
                    {
                        "berichtId": "b2c3d4e5-f6a7-8901-bcde-f12345678901",
                        "afzender": "00000005555555550000",
                        "ontvanger": { "type": "BSN", "waarde": "$ontvangerWaarde" },
                        "onderwerp": "Met bijlage",
                        "tijdstipOntvangst": "2026-03-09T09:15:02Z",
                        "publicatietijdstip": "2026-03-09T09:15:00Z",
                        "aantalBijlagen": 1,
                        "bijlagen": [
                            { "bijlageId": "aaaaaaaa-1111-2222-3333-aaaaaaaaaaaa", "naam": "doc.pdf" }
                        ],
                        "status": { "gelezen": true, "map": "archief", "gewijzigdOp": "2026-03-09T10:00:00Z" },
                        "_links": { "self": { "href": "/api/v1/berichten/b2c3d4e5-f6a7-8901-bcde-f12345678901" } }
                    }
                ],
                "page": 0,
                "pageSize": 20,
                "totalElements": 1,
                "totalPages": 1,
                "_links": { "self": { "href": "/api/v1/berichten?page=0&pageSize=20" } }
            }
        """.trimIndent()

        val response = objectMapper.readValue(json, MagazijnBerichtenResponse::class.java)
        val bericht = response.berichten.single()

        assertEquals(1, bericht.aantalBijlagen)
        assertEquals(1, bericht.bijlagen.size)
        assertEquals("doc.pdf", bericht.bijlagen.single().naam)
        val status = bericht.status
        assertNotNull(status)
        assertEquals(true, status!!.gelezen)
        assertEquals("archief", status.map)
    }

    @Test
    fun `respons zonder berichten-veld faalt deserialisatie`() {
        // Een respons waarin `berichten` ontbreekt (of hernoemd is) mag NIET stil als
        // "0 berichten, magazijn OK" deserialiseren — dat zou een contractbreuk maskeren.
        // Zonder default op `berichten` faalt Jackson hard op de ontbrekende key.
        val json = """
            {
                "page": 0,
                "pageSize": 20,
                "totalElements": 0,
                "totalPages": 0,
                "_links": { "self": { "href": "/api/v1/berichten?page=0&pageSize=20" } }
            }
        """.trimIndent()

        org.junit.jupiter.api.assertThrows<Exception> {
            objectMapper.readValue(json, MagazijnBerichtenResponse::class.java)
        }
    }

    @Test
    fun `expliciete lege berichten-array deserialiseert wel`() {
        // Regressie-guard: alleen een ONTBREKEND veld faalt; een expliciete lege array
        // (legitiem leeg magazijn) blijft gewoon deserialiseren.
        val response = objectMapper.readValue("""{"berichten":[]}""", MagazijnBerichtenResponse::class.java)

        assertTrue(response.berichten.isEmpty())
    }

    @Test
    fun `magazijn-respons zonder berichten-veld wordt geteld als mislukt`() {
        // End-to-end: serverA levert een respons zonder `berichten` (deserialisatie-fout);
        // serverB is spec-conform. De keten moet serverA als mislukt (FOUT) tellen i.p.v.
        // het stil te laten doorrollen als succesvol-met-0-berichten.
        WireMockMagazijnResource.serverA!!.stubFor(
            get(urlPathEqualTo("/api/v1/berichten"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                            """
                            {
                                "page": 0,
                                "pageSize": 20,
                                "totalElements": 0,
                                "totalPages": 0,
                                "_links": { "self": { "href": "/api/v1/berichten?page=0&pageSize=20" } }
                            }
                            """.trimIndent()
                        )
                )
        )
        stubMinimaal(WireMockMagazijnResource.serverB!!, "b2c3d4e5-f6a7-8901-bcde-f12345678901")

        val events = ophaalEvents()

        assertTrue(
            events.any { it is MagazijnBevragingMislukt && it.fout == MagazijnFoutStatus.FOUT },
            "Verwacht een FOUT-event voor het magazijn zonder berichten-veld, maar kreeg: $events",
        )
        assertTrue(events.any { it is OphalenGereed })
    }

    // Jackson zet het stuk antwoord dat niet paste in zijn melding, en in een berichtenlijst staan
    // de ontvanger en het onderwerp.
    @ParameterizedTest
    @CsvSource(
        delimiter = ';',
        value = [
            """{"berichten": [{"berichtId": "Aanslag voor BSN"}]}; Aanslag; veld=berichten[0].berichtId""",
            """{"berichten": [{"berichtId": "a1b2c3d4-e5f6-7890-abcd-ef1234567890", "onderwerp": DwangsomBSN}]}; Dwangsom; positie=1:""",
        ],
    )
    fun `een onleesbaar magazijnantwoord is mislukt, zonder het antwoord in de log`(antwoord: String, woord: String, plek: String) {
        WireMockMagazijnResource.serverA!!.stubFor(
            get(urlPathEqualTo("/api/v1/berichten")).willReturn(
                aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                    .withBody(antwoord.replace("BSN", ontvangerWaarde)),
            ),
        )
        stubMinimaal(WireMockMagazijnResource.serverB!!, "b2c3d4e5-f6a7-8901-bcde-f12345678901")

        val (events, log) = Logvanger().use { vanger -> ophaalEvents() to vanger.tekst() }

        assertTrue(events.any { it is MagazijnBevragingMislukt }, "$events")
        assertTrue("leverde onleesbare JSON-respons" in log, log)
        assertTrue("com.fasterxml.jackson" in log, "het type van de oorzaak hoort in het spoor: $log")
        assertTrue(plek in log, log)
        (herkenbareDelen(ontvangerWaarde) + woord).forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
    }

    // Zonder body ook: de status moet voorgaan op het parsen van het antwoord.
    @ParameterizedTest
    @ValueSource(strings = ["", "<html>Verplaatst</html>"])
    fun `een magazijn dat doorverwijst noemt de status in de log`(body: String) {
        WireMockMagazijnResource.serverA!!.stubFor(
            get(urlPathEqualTo("/api/v1/berichten")).willReturn(
                aResponse().withStatus(301).withHeader("Location", "https://elders.invalid").withHeader("Content-Type", "text/html").withBody(body),
            ),
        )
        stubMinimaal(WireMockMagazijnResource.serverB!!, "b2c3d4e5-f6a7-8901-bcde-f12345678901")

        val (events, log) = Logvanger().use { vanger -> ophaalEvents() to vanger.tekst() }

        assertTrue(events.any { it is MagazijnBevragingMislukt }, "$events")
        assertTrue("verwijst door (status=301)" in log, log)
    }

    @ParameterizedTest
    @CsvSource(
        "CONNECTION_RESET_BY_PEER, niet bereikbaar",
        "EMPTY_RESPONSE, niet bereikbaar",
        "RANDOM_DATA_THEN_CLOSE, niet bereikbaar",
        "MALFORMED_RESPONSE_CHUNK, verbrak de verbinding vóór het einde van zijn antwoord",
    )
    fun `een magazijn dat de verbinding verbreekt telt als netwerkfout, niet als eigen fout`(fout: Fault, reden: String) {
        WireMockMagazijnResource.serverA!!.stubFor(
            get(urlPathEqualTo("/api/v1/berichten")).willReturn(aResponse().withStatus(200).withFault(fout)),
        )
        stubMinimaal(WireMockMagazijnResource.serverB!!, "b2c3d4e5-f6a7-8901-bcde-f12345678901")

        val (events, log, regels) = Logvanger().use { vanger -> Triple(ophaalEvents(), vanger.tekst(), vanger.regels()) }
        val magazijnregels = regels.filter { reden in it.message + it.parameters?.joinToString() }

        assertTrue(events.any { it is MagazijnBevragingMislukt && it.fout == MagazijnFoutStatus.FOUT }, "$events")
        assertEquals(listOf("WARN"), magazijnregels.map { it.level.name.replace("WARNING", "WARN") }, log)
        assertFalse("Onverwachte fout bij magazijn" in log, log)
        assertTrue("(WireMock Magazijn A) $reden" in log, log)
    }

    @Test
    fun `keten met minimale spec-conforme magazijn-bodies levert geen FOUT op`() {
        // Echte end-to-end aanroep over WireMock met dezelfde minimale body.
        // Dit zou bij een DTO/spec-mismatch een FOUT-event in de SSE-stream
        // opleveren (deserialisatie-fout); succes betekent dat de keten zonder
        // NPE doorrolt.
        stubMinimaal(WireMockMagazijnResource.serverA!!, "a1b2c3d4-e5f6-7890-abcd-ef1234567890")
        stubMinimaal(WireMockMagazijnResource.serverB!!, "b2c3d4e5-f6a7-8901-bcde-f12345678901")

        val events = ophaalEvents()

        assertTrue(events.any { it is OphalenGereed })
        assertFalse(
            events.any { it is MagazijnBevragingMislukt || it is OphalenFout },
            "Verwacht geen FOUT-event bij minimale spec-conforme magazijn-body, maar kreeg: $events",
        )
    }

    private fun ophaalEvents(voor: Bsn = ontvanger): List<MagazijnEvent> =
        sessiecache.ophalen(voor).collect().asList().await().atMost(java.time.Duration.ofSeconds(15))

    private fun stubMinimaal(server: com.github.tomakehurst.wiremock.WireMockServer, berichtId: String) {
        server.stubFor(
            get(urlPathEqualTo("/api/v1/berichten"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(
                            """
                            {
                                "berichten": [
                                    {
                                        "berichtId": "$berichtId",
                                        "afzender": "00000001234567890000",
                                        "ontvanger": { "type": "BSN", "waarde": "$ontvangerWaarde" },
                                        "onderwerp": "Minimaal",
                                        "tijdstipOntvangst": "2026-03-10T14:30:05Z",
                                        "publicatietijdstip": "2026-03-10T14:30:00Z",
                                        "aantalBijlagen": 0,
                                        "bijlagen": [],
                                        "_links": { "self": { "href": "/api/v1/berichten/$berichtId" } }
                                    }
                                ],
                                "page": 0,
                                "pageSize": 20,
                                "totalElements": 1,
                                "totalPages": 1,
                                "_links": { "self": { "href": "/api/v1/berichten?page=0&pageSize=20" } }
                            }
                            """.trimIndent()
                        )
                )
        )
    }
}
