package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.model.Request
import com.atlassian.oai.validator.model.SimpleResponse
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured
import io.restassured.RestAssured.given
import io.restassured.config.EncoderConfig
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import jakarta.ws.rs.InternalServerErrorException
import jakarta.ws.rs.NotFoundException
import jakarta.ws.rs.ProcessingException
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.BeheerhandelingOpslag
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerhandeling
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.BeheerhandelingenTest
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Handelinguitkomst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.NagebootsteKeycloak
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.validatie.MockProfielServiceClient
import nl.rijksoverheid.moz.fbs.common.profiel.PartijResponse
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.Socket
import java.net.URL
import java.util.Base64

/** Met de hand aanleveren over HTTP, op de beheerpoort: wie het mag, wat er gebeurt en wat er geweigerd wordt. */
@QuarkusTest
@TestProfile(BeheerhandelingenTest.Profiel::class)
class MetDeHandAanleverenTest {

    @TestHTTPResource(value = "/beheerportaal/v1/aanleveringen", management = true)
    lateinit var adres: URL

    @Inject
    lateinit var opslag: BeheerhandelingOpslag

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    @RestClient
    lateinit var profiel: MockProfielServiceClient

    private val keycloak get() = BeheerhandelingenTest.Keycloak.server

    private lateinit var profielVooraf: (String, String) -> PartijResponse

    @BeforeEach
    fun opzet() {
        QuarkusTransaction.requiringNew().run {
            listOf("beheerhandelingen", "publicatie_deliveries", "bericht_status", "bijlagen", "berichten").forEach {
                entityManager.createNativeQuery("DELETE FROM $it").executeUpdate()
            }
        }

        profielVooraf = profiel.antwoordSupplier
        profiel.antwoordSupplier = { _, _ -> MockProfielServiceClient.defaultPartij(NagebootsteKeycloak.OIN) }
    }

    @AfterEach
    fun herstel() {
        profiel.antwoordSupplier = profielVooraf
    }

    private fun rol(naam: String, oin: String = NagebootsteKeycloak.OIN) = keycloak.token("magazijn-$oin-$naam")

    private fun leverAan(body: String, token: String? = rol("beheerder"), filter: OpenApiValidationFilter = alleenAntwoord): ValidatableResponse {
        val verzoek = given().filter(filter).contentType(ContentType.JSON).header("Authorization", "Bearer $PORTAAL").body(body)

        token?.let { verzoek.header("X-Beheerder-Token", it) }

        return verzoek.`when`().post(adres).then()
    }

    private fun handeling(): Beheerhandeling = opslag.lees(0, 10).handelingen.single()

    private fun rijen(sql: String): List<Any?> = QuarkusTransaction.requiringNew().call { entityManager.createNativeQuery(sql).resultList }

    private fun aantalBerichten() = rijen("SELECT 1 FROM berichten").size

    // --- aanleveren ----------------------------------------------------------------------------------

    @Test
    fun `een beheerder levert een bericht aan namens de eigen organisatie`() {
        val id = leverAan(verzoek(), filter = contract).statusCode(201)
            .header("Cache-Control", equalTo("no-store"))
            .extract().path<String>("berichtId")

        assertEquals(listOf<Any?>(id), rijen("SELECT CAST(bericht_id AS VARCHAR) FROM berichten WHERE afzender = '${NagebootsteKeycloak.OIN}'"))
        assertEquals(NagebootsteKeycloak.SUB, handeling().beheerder)
        assertEquals(id, handeling().betreft)
        assertEquals(Handelinguitkomst.GESLAAGD, handeling().uitkomst)
        assertTrue(rijen("SELECT 1 FROM publicatie_deliveries").isNotEmpty(), "het bericht wordt niet gepubliceerd")
    }

    @Test
    fun `een afzender in het verzoek telt niet`() {
        leverAan(verzoek(extra = """, "afzender": "00000001003214345000"""")).statusCode(201)

        assertEquals(listOf<Any?>(NagebootsteKeycloak.OIN), rijen("SELECT afzender FROM berichten"))
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 2])
    fun `bijlagen en het publicatietijdstip komen mee`(aantal: Int) {
        val bijlagen = (1..aantal).joinToString { bijlage(naam = "b$it.pdf", inhoud = "inhoud $it") }

        leverAan(verzoek(extra = """, "publicatietijdstip": "2030-01-02T03:04:05Z", "bijlagen": [$bijlagen]"""), filter = contract)
            .statusCode(201)
            .body("publicatietijdstip", equalTo("2030-01-02T03:04:05Z"))

        val opgeslagen = rijen("SELECT naam || '=' || convert_from(content, 'UTF8') FROM bijlagen ORDER BY naam")

        assertEquals((1..aantal).map { "b$it.pdf=inhoud $it" }, opgeslagen)
    }

    // --- wie het mag ---------------------------------------------------------------------------------

    @Test
    fun `zonder de rol beheerder bij dit magazijn is het een 403, zonder spoor en zonder bericht`() {
        val tokens = listOf(null, "onzin", rol("meekijker"), rol("logboekinzage"), rol("beheerder", oin = "00000001823288444000"))

        for (token in tokens) {
            leverAan(verzoek(), token).statusCode(403).body("type", equalTo("urn:fbs:fout:geen-toegang"))
        }

        assertEquals(0, aantalBerichten())
        assertTrue(opslag.lees(0, 10).handelingen.isEmpty())
    }

    @Test
    fun `zonder het token van het portaal is het een 401`() {
        given().contentType(ContentType.JSON).header("X-Beheerder-Token", rol("beheerder")).body(verzoek().toByteArray())
            .`when`().post(adres).then().statusCode(401)

        assertEquals(0, aantalBerichten())
    }

    // --- weigeren ------------------------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("ongeldig")
    fun `ongeldige invoer is een 400 met de reden, zonder de ontvanger in antwoord of log`(geval: String, body: String, reden: String) {
        val log = Logvanger().use { logvanger ->
            val antwoord = leverAan(body).statusCode(400).body("type", equalTo("urn:fbs:fout:ongeldig-verzoek")).body("detail", containsString(reden))
                .extract().asString()

            NUMMERS.flatMap(::herkenbareDelen).forEach { assertFalse(it in antwoord, "'$it' staat in het antwoord bij $geval") }
            logvanger.tekst()
        }

        NUMMERS.flatMap(::herkenbareDelen).forEach { assertFalse(it in log, "'$it' staat in de log bij $geval: $log") }
        assertEquals(0, aantalBerichten())
    }

    @Test
    fun `een geweigerde aanlevering staat als mislukt in het spoor`() {
        leverAan(verzoek(waarde = ONGELDIG_BSN)).statusCode(400)

        assertEquals(Handelinguitkomst.MISLUKT, handeling().uitkomst)
        assertEquals(null, handeling().betreft)
    }

    @Test
    fun `ontvangt de ontvanger geen berichten van deze organisatie, dan is dat een 409 met de reden`() {
        profiel.antwoordSupplier = { _, _ -> MockProfielServiceClient.defaultPartij("00000001823288444000") }

        leverAan(verzoek()).statusCode(409)
            .body("type", equalTo("urn:fbs:fout:conflict"))
            .body("detail", containsString("geen actieve berichtenbox-voorkeur"))

        assertEquals(0, aantalBerichten())
    }

    @ParameterizedTest
    @MethodSource("storingen")
    fun `is de toestemming niet te controleren, dan is het een 503`(storing: RuntimeException, wachttijd: String?) {
        profiel.antwoordSupplier = { _, _ -> throw storing }

        leverAan(verzoek()).statusCode(503)
            .header("Retry-After", equalTo(wachttijd))
            .body("type", equalTo("urn:fbs:fout:tijdelijk-niet-beschikbaar"))
            .body("detail", containsString("toestemmingscontrole"))
            .body(not(containsString("geheim")))

        assertEquals(0, aantalBerichten())
    }

    @Test
    fun `een onverwachte fout is gemaskeerd, met een id`() {
        profiel.antwoordSupplier = { _, _ -> error("geheim") }

        leverAan(verzoek()).statusCode(500)
            .body("type", equalTo("urn:fbs:fout:interne-fout"))
            .body("instance", containsString("urn:uuid:"))
            .body(not(containsString("geheim")))
    }

    // Alleen de headers: de server antwoordt op de aangekondigde grootte en leest de body niet.
    @Test
    fun `een verzoek boven 40 MiB is een 413`() {
        val antwoord = stuurAlleenHeaders(adres, 40L * 1024 * 1024 + 1, "Authorization: Bearer $PORTAAL", "X-Beheerder-Token: ${rol("beheerder")}")

        val (kop, body) = antwoord.split("\r\n\r\n", limit = 2)
        val respons = SimpleResponse.Builder(kop.substringAfter(' ').substringBefore(' ').toInt()).withBody(body)

        for (regel in kop.lines().drop(1)) respons.withHeader(regel.substringBefore(':'), regel.substringAfter(':').trim())

        val rapport = validator.validateResponse("/q/beheerportaal/v1/aanleveringen", Request.Method.POST, respons.build())

        assertTrue(" 413 " in kop, antwoord)
        assertFalse(rapport.hasErrors(), rapport.messages.toString())
        assertTrue("urn:fbs:fout:ongeldig-verzoek" in body, antwoord)
    }

    // De server neemt het verzoek aan en wacht op de body; een antwoord zou een weigering zijn.
    @Test
    fun `een verzoek van precies 40 MiB wordt niet om zijn grootte geweigerd`() {
        val antwoord = stuurAlleenHeaders(
            adres,
            40L * 1024 * 1024,
            "Authorization: Bearer $PORTAAL",
            "X-Beheerder-Token: ${rol("beheerder")}",
            wachttijd = 1_500,
        )

        assertEquals("", antwoord)
    }

    @Test
    fun `zonder geldig token volgt de 401 voordat de body gelezen is`() {
        val antwoord = stuurAlleenHeaders(adres, 39L * 1024 * 1024)

        assertTrue(" 401 " in antwoord, antwoord)
    }

    @ParameterizedTest
    @CsvSource("0, 201", "1, 400")
    fun `een bijlage van 25 MiB mag, en een byte meer niet`(extra: Int, status: Int) {
        val inhoud = "x".repeat(25 * 1024 * 1024 + extra)

        leverAan(verzoek(extra = """, "bijlagen": [${bijlage(inhoud = inhoud)}]""")).statusCode(status)
            .body("detail", if (status == 400) containsString("max 25 MiB") else nullValue())
    }

    @Test
    fun `staat het circuit open, dan is het een 503 en staat de handeling als mislukt in het spoor`() {
        profiel.antwoordSupplier = { _, _ -> throw CircuitBreakerOpenException("open") }

        leverAan(verzoek()).statusCode(503).body("type", equalTo("urn:fbs:fout:tijdelijk-niet-beschikbaar"))

        assertEquals(Handelinguitkomst.MISLUKT, handeling().uitkomst)
    }

    @ParameterizedTest
    @CsvSource("Application/JSON; charset=utf-8, 201", "application/jsonx, 415", "application/json-patch+json, 415", "text/plain, 415")
    fun `alleen application-json mag, ongeacht hoofdletters en parameters`(mediatype: String, status: Int) {
        given().filter(alleenAntwoord).config(ELK_MEDIATYPE).contentType(mediatype).header("Authorization", "Bearer $PORTAAL")
            .header("X-Beheerder-Token", rol("beheerder")).body(verzoek())
            .`when`().post(adres).then().statusCode(status)
    }

    @ParameterizedTest
    @ValueSource(strings = ["GET", "PUT", "DELETE"])
    fun `elke andere methode is een 405 met Allow`(methode: String) {
        given().header("Authorization", "Bearer $PORTAAL").`when`().request(methode, adres).then()
            .statusCode(405).header("Allow", equalTo("POST")).header("Retry-After", nullValue())
    }

    companion object {
        /** REST-assured weigert zelf een mediatype dat het niet kent. */
        private val ELK_MEDIATYPE = RestAssured.config().encoderConfig(
            EncoderConfig.encoderConfig()
                .encodeContentTypeAs("application/jsonx", ContentType.TEXT)
                .encodeContentTypeAs("application/json-patch+json", ContentType.TEXT),
        )

        private const val PORTAAL = "test-portaal-token"
        private const val BSN = "999993653"
        private const val ONGELDIG_BSN = "999993654"
        private const val SPEC = "beheerportaal/berichtenmagazijn-beheerportaal-api.yaml"

        /** Te herkennen in een lek: het geldige, en wat de ongeldige verzoeken sturen. */
        private val NUMMERS = listOf(BSN, ONGELDIG_BSN, "99999365x")

        private val validator = OpenApiInteractionValidator.createFor(SPEC).withBasePathOverride("/q/beheerportaal/v1").build()

        private val contract = OpenApiValidationFilter(validator)

        /** Voor verzoeken die met opzet ongeldig zijn: alleen het antwoord hoeft te kloppen. */
        private val alleenAntwoord = OpenApiValidationFilter(
            OpenApiInteractionValidator.createFor(SPEC).withBasePathOverride("/q/beheerportaal/v1")
                .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
                .build(),
        )

        private fun verzoek(waarde: String = BSN, type: String = "BSN", onderwerp: String = "Onderwerp", extra: String = ""): String =
            """{"ontvanger": {"type": "$type", "waarde": "$waarde"}, "onderwerp": ${ObjectMapper().writeValueAsString(onderwerp)}, "inhoud": "Tekst"$extra}"""

        /** Stuurt alleen de headers van een POST, met een aangekondigde body die nooit komt, en leest het antwoord. */
        private fun stuurAlleenHeaders(adres: URL, lengte: Long, vararg headers: String, wachttijd: Int = 5_000): String = Socket(adres.host, adres.port).use { socket ->
            socket.soTimeout = wachttijd
            val regels = listOf("POST ${adres.path} HTTP/1.1", "Host: ${adres.host}", "Content-Type: application/json", "Content-Length: $lengte", *headers)

            socket.getOutputStream().write((regels.joinToString("\r\n") + "\r\n\r\n").toByteArray())

            // Eén read kan de body van het antwoord missen; lees tot de server zwijgt of sluit.
            val gelezen = StringBuilder()
            val buffer = ByteArray(8192)

            runCatching {
                while (true) {
                    val aantal = socket.getInputStream().read(buffer)

                    if (aantal < 0) break

                    gelezen.append(String(buffer, 0, aantal))
                    socket.soTimeout = 500
                }
            }

            gelezen.toString()
        }

        private fun bijlage(naam: String = "b.pdf", type: String = "application/pdf", inhoud: String = "inhoud"): String =
            """{"naam": "$naam", "mimeType": "$type", "inhoud": "${Base64.getEncoder().encodeToString(inhoud.toByteArray())}"}"""

        @JvmStatic
        fun ongeldig() = listOf(
            Arguments.of("bsn zonder elfproef", verzoek(waarde = ONGELDIG_BSN), "elfproef"),
            Arguments.of("bsn met een letter", verzoek(waarde = "99999365x"), "waarde"),
            Arguments.of("onbekend type", verzoek(type = BSN), "JSON"),
            Arguments.of("geen ontvanger", """{"onderwerp": "o", "inhoud": "i"}""", "ontvanger"),
            Arguments.of("leeg onderwerp", verzoek(onderwerp = ""), "onderwerp"),
            Arguments.of("onderwerp van spaties", verzoek(onderwerp = " "), "Onderwerp"),
            Arguments.of("te lang onderwerp", verzoek(onderwerp = "o".repeat(256)), "onderwerp"),
            Arguments.of("geen pdf", verzoek(extra = """, "bijlagen": [${bijlage(type = "image/png")}]"""), "application/pdf"),
            Arguments.of("tweede bijlage zonder naam", verzoek(extra = """, "bijlagen": [${bijlage()}, ${bijlage(naam = "")}]"""), "naam"),
            Arguments.of("lege bijlage in de lijst", verzoek(extra = """, "bijlagen": [null]"""), "bijlage"),
            Arguments.of("geen base64", verzoek(extra = """, "bijlagen": [{"naam": "b", "mimeType": "application/pdf", "inhoud": "$BSN!"}]"""), "JSON"),
            Arguments.of("geen tijdstip", verzoek(extra = """, "publicatietijdstip": "$BSN x""""), "publicatietijdstip"),
            Arguments.of("onleesbaar", """{"ontvanger": x$BSN}""", "JSON"),
            Arguments.of("leeg", "", "JSON"),
            Arguments.of("null", "null", "leeg"),
        )

        @JvmStatic
        fun storingen() = listOf(
            Arguments.of(ProcessingException("geheim"), null),
            Arguments.of(InternalServerErrorException("geheim"), null),
            Arguments.of(NotFoundException("geheim"), "30"),
        )
    }
}
