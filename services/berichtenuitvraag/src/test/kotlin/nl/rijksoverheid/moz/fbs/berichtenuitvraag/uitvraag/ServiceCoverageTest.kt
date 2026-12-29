package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.any
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.notMatching
import com.github.tomakehurst.wiremock.client.WireMock.patch as wmPatch
import com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching
import com.github.tomakehurst.wiremock.client.WireMock.equalTo as wmEqualTo
import com.github.tomakehurst.wiremock.http.Fault
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.berichtensessiecache.SessiecacheException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Bericht
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.BijlageSamenvatting
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.BerichtenPagina
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasKey
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import java.time.Instant
import java.util.UUID
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Volledigheid

/**
 * Vult coverage-gaten in de services aan: pure unit-tests (MockK) tellen niet
 * mee voor quarkus-jacoco, dus de happy paths van [BerichtenlijstService],
 * [BerichtOphaalService] en de bijlage-foutafhandeling worden hier via een
 * @QuarkusTest end-to-end geraakt. De sessiecache-facade is in-memory
 * ([MockSessiecache]); de magazijnen blijven echte HTTP-mocks (WireMock).
 */
@QuarkusTest
@TestProfile(MockSessiecacheProfile::class)
@QuarkusTestResource(value = WireMockBackendsResource::class, restrictToAnnotatedClass = true)
class ServiceCoverageTest {

    @Inject
    lateinit var sessiecache: MockSessiecache

    /** Een lopende sessie van de standaard-ontvanger; zonder die weigert de sessiecontrole elk berichtenpad. */
    private lateinit var sessie: String

    @BeforeEach
    fun reset() {
        sessiecache.reset()
        sessie = sessiecache.sessieVoor()
        WireMockBackendsResource.magazijnA.resetAll()
        WireMockBackendsResource.magazijnB.resetAll()
    }

    @Test
    fun `lijst geeft pagina-queryparams door aan de facade`() {
        // Regressie-guard: de uitvraag-API adverteert `pagina`/`paginaGrootte`; de
        // facade krijgt die waarden 1-op-1 (JAX-RS dropt een verkeerd gebonden
        // parameternaam stil, waardoor de cache altijd op default-pagina 0 zou vallen).
        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .queryParam("pagina", "1")
            .queryParam("paginaGrootte", "50")
            .`when`()
            .get("/api/v1/berichten")
            .then()
            .statusCode(200)

        assertEquals(1, sessiecache.laatstePagina)
        assertEquals(50, sessiecache.laatsteGrootte)
    }

    @Test
    fun `zoek bereikt de facade met q`() {
        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .queryParam("q", "rente")
            .`when`()
            .get("/api/v1/berichten/_zoeken")
            .then()
            .statusCode(200)

        assertEquals("rente", sessiecache.laatsteZoekQ)
    }

    @Test
    fun `bericht-detail bereikt BerichtOphaalService_haalBericht`() {
        val id = UUID.randomUUID()
        seedBericht(id)
        stubMagazijnDetail(id, "Tekst uit het magazijn")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(200)
            .body("berichtId", equalTo(id.toString()))
            .body("inhoud", equalTo("Tekst uit het magazijn"))
    }

    @Test
    fun `bericht-detail geeft 502 als het bronmagazijn de tekst niet levert`() {
        // De tekst staat niet in de cache: valt het bronmagazijn uit, dan is dit ene bericht
        // niet te openen. De lijst blijft wél werken — dat is de degradatie-eigenschap, en die
        // wordt hieronder meegetoetst.
        val id = UUID.randomUUID()
        seedBericht(id)
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$id"))
                .willReturn(aResponse().withStatus(500)),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(502)

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten")
            .then()
            .statusCode(200)
    }

    @Test
    fun `bericht-detail geeft 502 als het magazijn een antwoord zonder tekst levert`() {
        // Een 200 met een body die niet op het contract past is een upstream-storing. Zonder
        // eigen afhandeling landt de Jackson-fout op de 400-mapper en leest de gebruiker dat
        // zíjn verzoek fout is, terwijl de fout volledig bovenstrooms zit.
        val id = UUID.randomUUID()
        seedBericht(id)
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$id")).willReturn(
                aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("""{}"""),
            ),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(502)
    }

    /**
     * Een onleesbaar antwoord is een storing bij het magazijn, en de melding van Jackson citeert het
     * token dat niet paste. Komt daar een ontvanger in voor, dan hoort die niet in de log. De
     * REST-client levert zo'n antwoord als een 200 met de Jackson-fout als cause.
     */
    @Test
    fun `bericht-detail geeft 502 bij een onleesbaar antwoord, zonder het antwoord in de log`() {
        val id = UUID.randomUUID()
        seedBericht(id)
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$id")).willReturn(
                aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("""{"ontvanger": x999993653}"""),
            ),
        )

        val log = Logvanger().use { logvanger ->
            given()
                .header("X-Ontvanger", "BSN:999990019")
                .header("X-Sessie", sessie)
                .`when`()
                .get("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
                .then()
                .statusCode(502)

            logvanger.tekst()
        }

        assertTrue(log.contains("upstream non-4xx (status=200)"), log)
        assertTrue(log.contains("com.fasterxml.jackson.core.JsonParseException"), "het type van de cause hoort in het spoor: $log")
        herkenbareDelen("999993653").forEach { deel -> assertFalse(log.contains(deel), "'$deel' hoort niet in de log: $log") }
    }

    @Test
    fun `bericht-detail geeft 502 als het magazijn een lege berichttekst levert`() {
        // Een leeg scherm is voor de ontvanger niet te onderscheiden van een leeg bericht;
        // luid falen is hier het bruikbare signaal. Het contract eist een niet-lege tekst.
        val id = UUID.randomUUID()
        seedBericht(id)
        stubMagazijnDetail(id, "")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(502)
    }

    @ParameterizedTest
    @CsvSource("204,", "200, null", "200, {}", "200, '{\"inhoud\":null}'")
    fun `bericht-detail geeft 502 als het magazijn geen berichttekst levert`(status: Int, body: String?) {
        val id = UUID.randomUUID()
        seedBericht(id)
        val antwoord = aResponse().withStatus(status).withHeader("Content-Type", "application/json")
        body?.let(antwoord::withBody)
        WireMockBackendsResource.magazijnA.stubFor(get(urlPathEqualTo("/api/v1/berichten/$id")).willReturn(antwoord))

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(502)
    }

    @Test
    fun `elk bericht in de lijst draagt de naam van zijn eigen organisatie`() {
        // Twee magazijnen met verschillende namen in één antwoord: dat bewijst dat het veld per
        // bericht wordt opgezocht en niet één keer voor de hele lijst.
        seedBericht(UUID.randomUUID(), magazijnId = WireMockBackendsResource.OIN_B)
        seedBericht(UUID.randomUUID(), magazijnId = WireMockBackendsResource.OIN_A)

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten")
            .then()
            .statusCode(200)
            .body(
                "berichten.find { it.magazijnId == '${WireMockBackendsResource.OIN_B}' }.afzenderNaam",
                equalTo(WireMockBackendsResource.NAAM_B),
            )
            .body(
                "berichten.find { it.magazijnId == '${WireMockBackendsResource.OIN_A}' }.afzenderNaam",
                equalTo(WireMockBackendsResource.NAAM_A),
            )
            // `afzender` is uit het contract verdwenen: geen nummer meer dat zich als naam voordoet.
            .body("berichten[0]", not(hasKey("afzender")))
    }

    @Test
    fun `bericht-detail draagt de afzendernaam die het register voor het magazijn kent`() {
        val id = UUID.randomUUID()
        seedBericht(id, magazijnId = WireMockBackendsResource.OIN_B)
        // Het detailpad haalt de berichttekst bij het bronmagazijn; zonder deze stub strandt het
        // op een onbereikbaar magazijn voordat het aan de naam toekomt.
        WireMockBackendsResource.magazijnB.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$id")).willReturn(
                aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("""{"inhoud": "Tekst uit magazijn B"}"""),
            ),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_B}")
            .then()
            .statusCode(200)
            .body("afzenderNaam", equalTo(WireMockBackendsResource.NAAM_B))
            .body("$", not(hasKey("afzender")))
    }

    @Test
    fun `een magazijn dat uit het register verdween houdt de naam die met het bericht meeging`() {
        // Config-drift tijdens een lopende sessie: een geldige OIN die het register niet (meer)
        // kent. Het bericht draagt de naam van toen het werd opgeslagen; het veld is verplicht in
        // het contract, dus het mag ook dan niet wegvallen.
        seedBericht(UUID.randomUUID(), magazijnId = ONBEKENDE_OIN, afzenderNaam = "Gemeente Delft")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten")
            .then()
            .statusCode(200)
            .body("berichten[0].magazijnId", equalTo(ONBEKENDE_OIN))
            .body("berichten[0].afzenderNaam", equalTo("Gemeente Delft"))
    }

    @Test
    fun `een cache-entry met een niet-OIN magazijnId houdt eveneens zijn meegeschreven naam`() {
        // Andere tak dan hierboven: deze waarde haalt de OIN-validatie niet eens. Ook dan mag de
        // lijst niet omvallen en mag het verplichte veld niet wegvallen.
        seedBericht(UUID.randomUUID(), magazijnId = "magazijn-uit-een-oudere-staat", afzenderNaam = "Gemeente Delft")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten")
            .then()
            .statusCode(200)
            .body("berichten[0].afzenderNaam", equalTo("Gemeente Delft"))
    }

    @Test
    fun `bijlage-error met 5xx vanuit magazijn mapt naar 502 BadGateway`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId)
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId"))
                .willReturn(aResponse().withStatus(503)),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(502)
    }

    @Test
    fun `bijlage-error met 404 vanuit magazijn propageert als 404`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId)
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId"))
                .willReturn(aResponse().withStatus(404)),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(404)
    }

    @Test
    fun `bijlage-transport-fout vanuit magazijn mapt naar 502 BadGateway`() {
        // Connection-reset op de magazijn-bijlage-call = ProcessingException →
        // 502 (upstream-fout), niet 500 (onze fout).
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId)
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(502)
    }

    @ParameterizedTest
    @EnumSource(Fault::class)
    fun `een magazijn dat de verbinding verbreekt geeft bij elke aanroep 502`(fout: Fault) {
        val id = UUID.randomUUID()
        val pad = "/api/v1/berichten/$id"
        val magazijn = "?magazijnId=${WireMockBackendsResource.OIN_A}"
        seedBericht(id)
        WireMockBackendsResource.magazijnA.stubFor(
            any(urlPathMatching("$pad.*")).willReturn(aResponse().withStatus(200).withFault(fout)),
        )

        fun verzoek() = given().header("X-Ontvanger", "BSN:999990019").header("X-Sessie", sessie)

        val statussen = mapOf(
            "detail" to verzoek().get(pad + magazijn).statusCode(),
            "bijlage" to verzoek().get("$pad/bijlagen/${UUID.randomUUID()}$magazijn").statusCode(),
            "patch" to verzoek().contentType("application/merge-patch+json").body("""{"status":"gelezen"}""").patch(pad + magazijn).statusCode(),
            "delete" to verzoek().delete(pad + magazijn).statusCode(),
        )

        assertEquals(statussen.mapValues { 502 }, statussen)
    }

    @Test
    fun `bijlage 2xx zonder Content-Type mapt naar 502 BadGateway`() {
        // Een 2xx zonder Content-Type-header is een echte upstream-bug: zonder
        // mimeType kan de response-Content-Type niet bepaald worden → 502.
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId)
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId"))
                .willReturn(aResponse().withStatus(200).withBody("pdf-bytes")),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(502)
    }

    @Test
    fun `bijlage met gevaarlijk text-html Content-Type wordt geforceerd tot attachment-download`() {
        // End-to-end-bewijs van de stored-XSS-bescherming via de echte HTTP-stack:
        // resource zet BIJLAGE_MIME_TYPE_PROPERTY → BijlageContentTypeFilter zet
        // Content-Disposition: attachment. Een magazijn dat `text/html` (renderbaar
        // in de browser) levert, mag NOOIT inline gerenderd worden; de attachment-
        // header dwingt af dat de browser dít als download behandelt i.p.v. uit te
        // voeren. text/html is een parsebaar MIME-type, dus de Content-Type passeert
        // hier 1-op-1 — de dispositie is in dit geval de XSS-mitigatie.
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId, bijlagen = listOf(BijlageSamenvatting(bijlageId, "kwaad.html")))
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/html")
                        .withBody("<script>alert(1)</script>"),
                ),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(200)
            .header("Content-Disposition", "attachment; filename=\"kwaad.html\"; filename*=UTF-8''kwaad.html")
    }

    @Test
    fun `bijlage met een veilig te tonen type mag inline, met de naam uit de sessiecache`() {
        // Tegenhanger van de test hierboven: een PDF voert niets uit in de browser, dus
        // mag een afnemer hem tonen in plaats van wegschrijven. De naam komt uit het
        // bericht-detail in de cache, niet uit de magazijn-response.
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId, bijlagen = listOf(BijlageSamenvatting(bijlageId, "aanslag 2026.pdf")))
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/pdf")
                        .withBody(byteArrayOf(37, 80, 68, 70)),
                ),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(200)
            .header("Content-Disposition", "inline; filename=\"aanslag_2026.pdf\"; filename*=UTF-8''aanslag%202026.pdf")
    }

    @Test
    fun `bijlage die de sessiecache niet kent gaat zonder naam de deur uit`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId)
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/pdf")
                        .withBody(byteArrayOf(37, 80, 68, 70)),
                ),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(200)
            .header("Content-Disposition", "inline")
    }

    @Test
    fun `bijlage van een magazijn-B-bericht routeert naar de magazijn-B-mock, niet naar magazijn A`() {
        // Routerings-bewijs (security-grens): de cache levert het bron-magazijnId
        // (= afzender-OIN); MagazijnRouter moet daarop naar de júiste base-URL routeren.
        // De mocks voor OIN A en OIN B draaien op verschillende poorten, dus een
        // verkeerde route landt op de andere mock. We stubben de bijlage ALLEEN op
        // de magazijn-B-mock.
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId, magazijnId = WireMockBackendsResource.OIN_B)
        WireMockBackendsResource.magazijnB.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/pdf")
                        .withBody("pdf-bytes"),
                ),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=${WireMockBackendsResource.OIN_B}")
            .then()
            .statusCode(200)

        WireMockBackendsResource.magazijnB.verify(
            getRequestedFor(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId")),
        )
        WireMockBackendsResource.magazijnA.verify(
            0,
            getRequestedFor(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId")),
        )
    }

    // Noot: de fail-closed afhandeling van een ONparsebaar MIME-type (-> application/
    // octet-stream) wordt op unit-niveau getest in BijlageContentTypeFilterTest, waar de
    // property rechtstreeks gezet wordt. Een end-to-end variant met een onparsebare
    // upstream-Content-Type is bewust weggelaten: zo'n header breekt de REST-client al bij
    // het parsen van de upstream-response (voor onze filter draait), dus die test zou het
    // transport meten, niet de fail-closed-logica.

    @Test
    fun `PATCH status gelezen mapt naar magazijn-patch gelezen=true`() {
        val id = UUID.randomUUID()
        seedBericht(id)
        stubMagazijnPatchOk(id)

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .header("Content-Type", "application/merge-patch+json")
            .body("""{"status":"gelezen"}""")
            .`when`()
            .patch("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(200)

        // Assert de body op de wire: `status:gelezen` → `{"gelezen":true}` richting
        // magazijn. Zonder deze check zou een veld-rename of geïnverteerde mapping
        // door alle tests glippen (status 200 zegt niets over de payload).
        WireMockBackendsResource.magazijnA.verify(
            patchRequestedFor(urlPathEqualTo("/api/v1/berichten/$id"))
                .withRequestBody(matchingJsonPath("$.gelezen", wmEqualTo("true"))),
        )
    }

    @Test
    fun `PATCH status ongelezen mapt naar magazijn-patch gelezen=false`() {
        val id = UUID.randomUUID()
        seedBericht(id)
        stubMagazijnPatchOk(id)

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .header("Content-Type", "application/merge-patch+json")
            .body("""{"status":"ongelezen"}""")
            .`when`()
            .patch("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(200)

        WireMockBackendsResource.magazijnA.verify(
            patchRequestedFor(urlPathEqualTo("/api/v1/berichten/$id"))
                .withRequestBody(matchingJsonPath("$.gelezen", wmEqualTo("false"))),
        )
    }

    @Test
    fun `PATCH zonder status mapt naar magazijn-patch gelezen=null`() {
        val id = UUID.randomUUID()
        seedBericht(id)
        stubMagazijnPatchOk(id)

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .header("Content-Type", "application/merge-patch+json")
            .body("""{"map":"archief"}""")
            .`when`()
            .patch("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(200)

        // `gelezen` afwezig (Jackson non_null), alleen `map` doorgegeven: bevestigt
        // dat een afwezige status géén `gelezen=false` naar het magazijn stuurt.
        WireMockBackendsResource.magazijnA.verify(
            patchRequestedFor(urlPathEqualTo("/api/v1/berichten/$id"))
                .withRequestBody(matchingJsonPath("$.map", wmEqualTo("archief")))
                .withRequestBody(notMatching(".*gelezen.*")),
        )
    }

    @Test
    fun `lijst bouwt HAL-links met pagina-parameters en next-prev rond de huidige pagina`() {
        // De service bouwt de links zelf uit BerichtenPagina (geen REST-vertaling meer);
        // pagina 1 van 3 → self/prev/next met de uitvraag-parameternamen.
        sessiecache.lijstResultaat = BerichtenPagina(
            berichten = emptyList(),
            page = 1,
            pageSize = 50,
            totalElements = 150,
            totalPages = 3,
            volledigheid = Volledigheid.VOLLEDIG,
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .queryParam("pagina", "1")
            .queryParam("paginaGrootte", "50")
            .`when`()
            .get("/api/v1/berichten")
            .then()
            .statusCode(200)
            .body("_links.self.href", containsString("pagina=1"))
            .body("_links.self.href", containsString("paginaGrootte=50"))
            .body("_links.next.href", containsString("pagina=2"))
            .body("_links.prev.href", containsString("pagina=0"))
    }

    // ───── lees-paden: de cache-uitkomst bepaalt de status, geen kale 502 ─────

    @Test
    fun `bericht-detail bij een onbereikbare opslag geeft 503`() {
        val id = UUID.randomUUID()
        sessiecache.berichtFout = SessiecacheException.Onbereikbaar("Cache niet bereikbaar.")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$id?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(503)
            .contentType(containsString("application/problem+json"))
    }

    @Test
    fun `bericht-detail bij cache-miss geeft 404 (geen storing)`() {
        // null uit de facade = niet gevonden; geen upstream-storing.
        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/${UUID.randomUUID()}?magazijnId=${WireMockBackendsResource.OIN_A}")
            .then()
            .statusCode(404)
    }

    @Test
    fun `lijst bij een onbereikbare opslag geeft 503`() {
        sessiecache.lijstFout = SessiecacheException.Onbereikbaar("Cache niet bereikbaar.")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten")
            .then()
            .statusCode(503)
            .contentType(containsString("application/problem+json"))
            .header("Retry-After", "30")
    }

    @Test
    fun `lijst bij cache-nog-niet-gevuld propageert 409`() {
        // De gereed-status-gating van de facade (409) is een client-aanwijzing
        // (eerst _ophalen), geen upstream-storing — propageert dus 1-op-1.
        sessiecache.lijstFout = SessiecacheException.NogNietGevuld("Berichten zijn nog niet opgehaald.")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten")
            .then()
            .statusCode(409)
    }

    @Test
    fun `zoek bij een onbereikbare opslag geeft 503`() {
        sessiecache.zoekFout = SessiecacheException.Onbereikbaar("Cache niet bereikbaar.")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .queryParam("q", "rente")
            .`when`()
            .get("/api/v1/berichten/_zoeken")
            .then()
            .statusCode(503)
            .contentType(containsString("application/problem+json"))
    }

    // ───── multi-magazijn routing-mismatch end-to-end → 502 ─────

    @Test
    fun `bijlage met onbekend magazijnId uit cache geeft 502 zonder magazijn-call`() {
        val berichtId = UUID.randomUUID()
        val bijlageId = UUID.randomUUID()
        seedBericht(berichtId, magazijnId = "00000009999999999999")

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .get("/api/v1/berichten/$berichtId/bijlagen/$bijlageId?magazijnId=00000009999999999999")
            .then()
            .statusCode(502)

        WireMockBackendsResource.magazijnA.verify(
            0,
            getRequestedFor(urlPathEqualTo("/api/v1/berichten/$berichtId/bijlagen/$bijlageId")),
        )
    }

    @Test
    fun `PATCH met onbekende magazijnId-query geeft 502 zonder magazijn-call`() {
        // MagazijnRouter.forMagazijn gooit 502 als de id niet in het magazijnregister
        // staat — infrastructuur-mismatch, geen client-fout (4xx).
        val id = UUID.randomUUID()

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .header("Content-Type", "application/merge-patch+json")
            .body("""{"status":"gelezen"}""")
            .`when`()
            .patch("/api/v1/berichten/$id?magazijnId=00000009999999999999")
            .then()
            .statusCode(502)
    }

    @Test
    fun `DELETE met onbekende magazijnId-query geeft 502 zonder magazijn-call`() {
        val id = UUID.randomUUID()

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessie)
            .`when`()
            .delete("/api/v1/berichten/$id?magazijnId=00000009999999999999")
            .then()
            .statusCode(502)
    }

    private fun seedBericht(
        berichtId: UUID,
        magazijnId: String = WireMockBackendsResource.OIN_A,
        afzenderNaam: String = WireMockBackendsResource.NAAM_A,
        bijlagen: List<BijlageSamenvatting> = emptyList(),
    ) {
        sessiecache.zet(Bericht(
            berichtId = berichtId,
            afzender = "00000001003214345000",
            afzenderNaam = afzenderNaam,
            ontvanger = Bsn("999990019"),
            onderwerp = "X",
            publicatietijdstip = Instant.parse("2026-05-26T10:00:00Z"),
            magazijnId = magazijnId,
            aantalBijlagen = bijlagen.size,
            bijlagen = bijlagen,
        ))
    }

    private fun stubMagazijnDetail(id: UUID, inhoud: String) {
        WireMockBackendsResource.magazijnA.stubFor(
            get(urlPathEqualTo("/api/v1/berichten/$id")).willReturn(
                aResponse().withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("""{"inhoud": "$inhoud"}"""),
            ),
        )
    }

    private fun stubMagazijnPatchOk(id: UUID) {
        WireMockBackendsResource.magazijnA.stubFor(
            wmPatch(urlPathEqualTo("/api/v1/berichten/$id"))
                .willReturn(aResponse().withStatus(204)),
        )
    }

    private companion object {

        // Geldige OIN die in geen enkele testconfiguratie is ingeschreven.
        private const val ONBEKENDE_OIN = "00000009999999990000"
    }
}
