package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.http.Fault
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import java.time.Duration
import java.time.Instant
import java.util.logging.Level
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import nl.rijksoverheid.moz.fbs.testhulp.ALLES
import nl.rijksoverheid.moz.fbs.testhulp.AfbrekendeServer
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.QUARKUS_REST_MET_INVOER
import nl.rijksoverheid.moz.fbs.testhulp.REST_CLIENT_LOGGING
import nl.rijksoverheid.moz.fbs.testhulp.VERTX_MET_ANTWOORD
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.awaitility.Awaitility.await
import org.eclipse.microprofile.config.ConfigProvider
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.jboss.logmanager.LogContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.hamcrest.Matchers.equalTo as is_

@QuarkusTest
@TestProfile(WachtrijProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class WachtrijResourceTest {

    private val magazijn = NagebootstMagazijn.server

    private val spec = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl(SPEC).build())

    // Voor een verzoek dat de spec bewust niet volgt: alleen het antwoord telt.
    private val alleenAntwoord = OpenApiValidationFilter(
        OpenApiInteractionValidator.createForSpecificationUrl(SPEC)
            .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
            .build(),
    )

    @BeforeEach
    fun herstel() = magazijn.resetAll()

    private fun magazijnGeeft(antwoord: ResponseDefinitionBuilder) {
        magazijn.stubFor(get(urlPathEqualTo(NagebootstMagazijn.PAD)).willReturn(antwoord))
    }

    @Test
    fun `een lege wachtrij`() {
        magazijnGeeft(okJson(Magazijnantwoorden.LEEG))

        given().filter(spec).`when`().get(WACHTEND).then()
            .statusCode(200)
            .header("API-Version", "0.2.0")
            .body("aanmeldingen", empty<Any>())
            .body("totalElements", is_(0))
            .body("totalPages", is_(0))
    }

    @Test
    fun `een aanmelding zonder mislukte poging heeft geen oorzaak`() {
        magazijnGeeft(okJson(Magazijnantwoorden.EEN))

        given().filter(spec).`when`().get(WACHTEND).then()
            .statusCode(200)
            .body("aanmeldingen.id", contains(7))
            .body("aanmeldingen[0].containsKey('oorzaak')", is_(false))
            .body("aanmeldingen[0].containsKey('httpStatus')", is_(false))
    }

    @Test
    fun `meer aanmeldingen houden hun volgorde en elk hun eigen gegevens`() {
        magazijnGeeft(okJson(Magazijnantwoorden.MEER))

        given().filter(spec).`when`().get("/api/v1/aanmeldingen?status=MISLUKT&page=2&pageSize=2").then()
            .statusCode(200)
            .body("aanmeldingen.id", contains(11, 12))
            .body("bestemmingen.doel", contains("aanmeld", "notificatie")).body("bestemmingen.aantal", contains(2, 5))
            .body("aanmeldingen.doel", contains("notificatie", "aanmeld"))
            .body("aanmeldingen.pogingen", contains(3, 1))
            .body("aanmeldingen.oorzaak", contains("HTTP_FOUT", "TIMEOUT"))
            .body("aanmeldingen.httpStatus", contains(is_(503), nullValue()))
            .body("aanmeldingen.wachtSinds", contains("2026-12-23T09:00:00Z", "2026-12-23T09:30:00Z"))
            .body("aanmeldingen.volgendePoging", contains("2026-12-23T11:00:00Z", "2026-12-23T11:30:00Z"))
            .body("page", is_(2))
            .body("pageSize", is_(2))
            .body("totalElements", is_(7))
            .body("totalPages", is_(4))
            .body("_links.self.href", is_("/api/v1/aanmeldingen?status=MISLUKT&page=2&pageSize=2"))
    }

    // Hiertegen zet het scherm de wachttijd af, dus het moet de tijd van dit antwoord zijn.
    @Test
    fun `de lijst zegt wanneer hij is opgesteld`() {
        magazijnGeeft(okJson(Magazijnantwoorden.EEN))
        val voor = Instant.now()

        val opgesteldOp = Instant.parse(given().filter(spec).`when`().get(WACHTEND).then().statusCode(200).extract().path("opgesteldOp"))

        assertFalse(opgesteldOp.isBefore(voor))
        assertFalse(opgesteldOp.isAfter(Instant.now()))
    }

    @Test
    fun `de keuze en het token gaan mee naar het magazijn`() {
        magazijnGeeft(okJson(Magazijnantwoorden.LEEG))

        given().`when`().get("/api/v1/aanmeldingen?status=MISLUKT&page=3&pageSize=50").then().statusCode(200)

        magazijn.verify(
            1,
            getRequestedFor(urlPathEqualTo(NagebootstMagazijn.PAD))
                .withHeader("Authorization", equalTo("Bearer ${WachtrijProfiel.TOKEN}"))
                .withQueryParam("status", equalTo("MISLUKT"))
                .withQueryParam("page", equalTo("3"))
                .withQueryParam("pageSize", equalTo("50")),
        )
    }

    @Test
    fun `zonder pagina gelden de standaardwaarden`() {
        magazijnGeeft(okJson(Magazijnantwoorden.LEEG))

        given().`when`().get(WACHTEND).then().statusCode(200)

        magazijn.verify(
            getRequestedFor(urlPathEqualTo(NagebootstMagazijn.PAD))
                .withQueryParam("status", equalTo("WACHTEND"))
                .withQueryParam("page", equalTo("0"))
                .withQueryParam("pageSize", equalTo("20")),
        )
    }

    @Test
    fun `een oorzaak van een nieuwer magazijn wordt onbekend`() {
        magazijnGeeft(okJson(Magazijnantwoorden.MEER.replace("TIMEOUT", "NIEUWE_OORZAAK")))

        given().filter(spec).`when`().get(WACHTEND).then()
            .statusCode(200)
            .body("aanmeldingen.oorzaak", contains("HTTP_FOUT", "ONBEKEND"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "",
            "?status=",
            "?status=wachtend",
            "?status=KLAAR",
            "?status=WACHTEND&page=-1",
            "?status=WACHTEND&page=100001",
            "?status=WACHTEND&pageSize=0",
            "?status=WACHTEND&pageSize=101",
            "?status=WACHTEND&page=x",
            "?status=WACHTEND&pageSize=x",
            "?status=WACHTEND&page=99999999999",
            "?status=WACHTEND&page=",
            "?status=WACHTEND&pageSize=",
            "?status=WACHTEND&status=MISLUKT",
            "?status=WACHTEND&page=1&page=2",
        ],
    )
    fun `een ongeldige parameter geeft een 400 en bereikt het magazijn niet`(vraag: String) {
        given().filter(alleenAntwoord).`when`().get("/api/v1/aanmeldingen$vraag").then()
            .statusCode(400)
            .body("type", is_("urn:fbs:fout:ongeldig-verzoek"))

        magazijn.verify(0, getRequestedFor(urlPathEqualTo(NagebootstMagazijn.PAD)))
    }

    @ParameterizedTest
    @CsvSource(
        "400, urn:fbs:fout:keten-fout",
        "401, urn:fbs:fout:configuratie-mismatch",
        "403, urn:fbs:fout:configuratie-mismatch",
        "404, urn:fbs:fout:keten-fout",
        "500, urn:fbs:fout:keten-fout",
        "503, urn:fbs:fout:keten-fout",
    )
    fun `een foutantwoord van het magazijn wordt een 502`(status: Int, type: String) {
        magazijnGeeft(aResponse().withStatus(status).withBody("inhoud-van-het-magazijn"))

        given().filter(spec).`when`().get(WACHTEND).then()
            .statusCode(502)
            .body("type", is_(type))
            .body(not(containsString("inhoud-van-het-magazijn")))
    }

    @ParameterizedTest
    @EnumSource(Fault::class)
    fun `een verbroken verbinding wordt een 502`(storing: Fault) {
        magazijnGeeft(aResponse().withStatus(200).withHeader("Content-Type", "application/json").withFault(storing))

        given().filter(spec).`when`().get(WACHTEND).then().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    fun `een magazijn dat te lang wacht wordt een 502`() {
        magazijnGeeft(okJson(Magazijnantwoorden.LEEG).withFixedDelay(5000))

        given().filter(spec).`when`().get(WACHTEND).then().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "null", "geen json", "[]", """{"aanmeldingen":[]}""", """{"aanmeldingen":null}""", """{"aanmeldingen":[null],"page":0,"pageSize":20,"totalElements":1,"totalPages":1}""", """{"aanmeldingen":[{"id":1}],"page":0,"pageSize":20,"totalElements":1,"totalPages":1}"""])
    fun `een onleesbaar antwoord wordt een 502`(body: String) {
        magazijnGeeft(okJson(body))

        given().filter(spec).`when`().get(WACHTEND).then().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    // Een ontbrekend getal mag niet als 0 gelden: dan zegt het scherm dat er niets wacht.
    @ParameterizedTest
    @ValueSource(strings = ["page", "pageSize", "totalElements", "totalPages", "id", "doel", "wachtSinds", "pogingen", "volgendePoging"])
    fun `een antwoord zonder verplicht veld wordt een 502`(veld: String) {
        val volledig = ObjectMapper().readTree(Magazijnantwoorden.EEN) as ObjectNode
        val weg = listOf(volledig, volledig["aanmeldingen"][0] as ObjectNode).mapNotNull { it.remove(veld) }

        assertEquals(1, weg.size, "$veld staat niet precies één keer in het antwoord")
        magazijnGeeft(okJson(volledig.toString()))

        given().filter(spec).`when`().get(WACHTEND).then().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    fun `een ouder magazijn zonder aantallen per bestemming geeft gewoon een lijst`() {
        magazijnGeeft(okJson((ObjectMapper().readTree(Magazijnantwoorden.EEN) as ObjectNode).apply { remove("bestemmingen") }.toString()))

        given().filter(spec).`when`().get(WACHTEND).then().statusCode(200).body("aanmeldingen.id", contains(7)).body("bestemmingen", empty<Any>())
    }

    @Test
    fun `een onleesbaar antwoord heet in de log niet een foutstatus`() {
        magazijnGeeft(okJson("geen json"))

        val log = Logvanger().use { logvanger ->
            given().`when`().get(WACHTEND).then().statusCode(502)
            logvanger.tekst()
        }

        assertTrue("onleesbaar antwoord" in log, log)
    }

    @Test
    fun `een HTML-pagina in plaats van JSON wordt een 502`() {
        magazijnGeeft(aResponse().withHeader("Content-Type", "text/html").withBody("<html></html>"))

        given().filter(spec).`when`().get(WACHTEND).then().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    fun `het token en de inhoud van een fout komen niet in de log`() {
        magazijnGeeft(aResponse().withStatus(401).withBody("inhoud-van-het-magazijn"))

        val log = Logvanger().use { logvanger ->
            given().`when`().get(WACHTEND).then().statusCode(502)
            logvanger.tekst()
        }

        assertTrue("weigert het token" in log, log)
        assertFalse(WachtrijProfiel.TOKEN in log, "het token staat in de log")
        assertFalse("inhoud-van-het-magazijn" in log, log)
    }

    @Test
    @TestSecurity(user = "logboek", roles = ["magazijn-${Testrollen.MAGAZIJN_A}-logboekinzage"], augmentors = [Rolvertaling::class])
    fun `logboekinzage alleen opent de wachtrij niet`() {
        given().filter(spec).`when`().get(WACHTEND).then().statusCode(403)
    }

    @Test
    @TestSecurity(user = "ander-magazijn", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een rol van een ander magazijn opent de wachtrij niet`() {
        given().filter(spec).`when`().get(WACHTEND).then().statusCode(403)
        magazijn.verify(0, getRequestedFor(urlPathEqualTo(NagebootstMagazijn.PAD)))
    }

    @Test
    fun `een verkeerd mediatype geeft een 406`() {
        given().filter(alleenAntwoord).accept("application/xml").`when`().get(WACHTEND).then().statusCode(406)
    }

    @Test
    fun `de categorieën die invoer of headers loggen, staan vast`() {
        val config = ConfigProvider.getConfig()

        val vast = QUARKUS_REST_MET_INVOER.associateWith { "INFO" } + REST_CLIENT_LOGGING.associateWith { "WARN" } +
            VERTX_MET_ANTWOORD.associateWith { "OFF" }

        vast.forEach { (categorie, niveau) ->
            listOf("level", "min-level").forEach { sleutel ->
                assertEquals(niveau, config.getValue("quarkus.log.category.\"$categorie\".$sleutel", String::class.java), "$categorie $sleutel")
            }
        }
    }

    /**
     * Vert.x logt zelf, buiten de aanroeper om, en via de JBoss-`LogManager`; Quarkus REST logt in de test via de JDK. Eerst met de klem open, tegen een echte
     * server die een body stuurt waar de statusregel hoort; daarna of de klem in deze dienst dicht staat.
     */
    @Test
    fun `alleen geklemde categorieën citeren een antwoord dat geen geldige HTTP is`() {
        val waarde = "999993653"
        val loggers = LogContext.getLogContext()

        val (viaJboss, viaJdk) = AfbrekendeServer("""{"waarde":"$waarde"}""" + "\r\n\r\n").use { server ->
            Logvanger(open = ALLES).use { jdk ->
                Logvanger(open = ALLES + VERTX_MET_ANTWOORD, logger = { naam -> loggers.getLogger(naam) }).use { jboss ->
                    assertThrows<RuntimeException> { QuarkusRestClientBuilder.newBuilder().baseUri(server.url).build(MagazijnClient::class.java).instellingen(null) }

                    // De regel komt van de event loop, soms pas nadat de aanroeper zijn fout heeft. Komt hij niet, dan
                    // bewijst deze canary niets en faalt hij hier.
                    await().atMost(Duration.ofSeconds(5)).until { jboss.bronnenVan(herkenbareDelen(waarde)).isNotEmpty() }

                    jboss.bronnenVan(herkenbareDelen(waarde)) to jdk.bronnenVan(herkenbareDelen(waarde))
                }
            }
        }

        val geklemd = QUARKUS_REST_MET_INVOER

        assertEquals(VERTX_MET_ANTWOORD.toSet(), viaJboss)
        assertTrue(geklemd.containsAll(viaJdk), "ongeklemde categorieën citeren het antwoord: ${viaJdk - geklemd.toSet()}")
        VERTX_MET_ANTWOORD.forEach { categorie -> assertFalse(loggers.getLogger(categorie).isLoggable(Level.SEVERE), categorie) }
    }

    // De root staat open, dus dit vindt ook een categorie die een nieuwe Quarkus-versie toevoegt.
    @ParameterizedTest
    @ValueSource(strings = ["status", "page", "pageSize"])
    fun `alleen vastgezette categorieën citeren een parameter`(parameter: String) {
        val waarde = "99999365x"

        val bronnen = Logvanger(open = ALLES).use { logvanger ->
            given().queryParams(mapOf("status" to "WACHTEND") + (parameter to waarde)).`when`().get("/api/v1/aanmeldingen")
                .then().statusCode(400).body(not(containsString(waarde)))
            logvanger.bronnenVan(herkenbareDelen(waarde))
        }

        // Een getal gaat door de omzetting die de invoer citeert; zonder treffer meet deze test niets meer.
        if (parameter != "status") assertFalse(bronnen.isEmpty(), "geen enkele categorie citeert de invoer")

        assertTrue(QUARKUS_REST_MET_INVOER.containsAll(bronnen), "ongeklemde categorieën citeren de invoer: ${bronnen - QUARKUS_REST_MET_INVOER.toSet()}")
    }

    private companion object {
        const val SPEC = "openapi/beheerconsole-api.yaml"
        const val WACHTEND = "/api/v1/aanmeldingen?status=WACHTEND"
    }
}
