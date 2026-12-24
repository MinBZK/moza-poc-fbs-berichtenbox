package nl.rijksoverheid.moz.fbs.beheerconsole.aanleveren

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import nl.rijksoverheid.moz.fbs.beheerconsole.handelingen.MetToegangstoken
import nl.rijksoverheid.moz.fbs.beheerconsole.handelingen.TOKEN_VAN_BEHEERDER
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnantwoorden
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.NagebootstMagazijn
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.WachtrijProfiel
import nl.rijksoverheid.moz.fbs.testhulp.ALLES
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.QUARKUS_REST_MET_INVOER
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI
import java.util.Base64
import org.hamcrest.Matchers.equalTo as is_

@QuarkusTest
@TestProfile(WachtrijProfiel::class)
@TestSecurity(user = "alice", roles = [Testrollen.MAGAZIJN_A_BEHEERDER], augmentors = [Rolvertaling::class, MetToegangstoken::class])
class AanleveringenResourceTest {

    @TestHTTPResource("/")
    lateinit var portaal: URI

    private val magazijn = NagebootstMagazijn.server

    private val eigen get() = "http://${portaal.host}:${portaal.port}"

    @BeforeEach
    fun herstel() = magazijn.resetAll()

    private fun magazijnGeeft(antwoord: ResponseDefinitionBuilder) =
        magazijn.stubFor(post(urlEqualTo(NagebootstMagazijn.AANLEVERINGEN)).willReturn(antwoord))

    private fun aangenomen() = aResponse().withStatus(201).withHeader("Content-Type", "application/json").withBody(Magazijnantwoorden.AANGELEVERD)

    private fun leverAan(
        body: String = VERZOEK,
        origin: String? = eigen,
        header: String? = "scherm",
        filter: OpenApiValidationFilter = alleenAntwoord,
    ): ValidatableResponse {
        val verzoek = given().filter(filter).contentType(ContentType.JSON).body(body)

        origin?.let { verzoek.header("Origin", it) }
        header?.let { verzoek.header("X-Beheerportaal", it) }

        return verzoek.`when`().post(PAD).then()
    }

    private fun nietGevraagd() = magazijn.verify(0, postRequestedFor(anyUrl()))

    @ParameterizedTest
    @ValueSource(strings = [Magazijnantwoorden.AANLEVERING_KAAL, Magazijnantwoorden.AANLEVERING_VOL])
    fun `het verzoek gaat ongewijzigd door, met beide tokens`(body: String) {
        magazijnGeeft(aangenomen())

        leverAan(body, filter = contract).statusCode(201)
            .body("berichtId", is_("9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11"))
            .body("publicatietijdstip", is_("2026-12-24T09:00:00Z"))

        magazijn.verify(
            1,
            postRequestedFor(urlEqualTo(NagebootstMagazijn.AANLEVERINGEN))
                .withHeader("Authorization", equalTo("Bearer ${WachtrijProfiel.TOKEN}"))
                .withHeader("X-Beheerder-Token", equalTo(TOKEN_VAN_BEHEERDER))
                // Een ontbrekende lijst met bijlagen gaat als lege lijst door.
                .withRequestBody(equalToJson(body, true, true)),
        )
    }

    // Als Base64 ruim boven de 20 miljoen tekens die Jackson standaard aanneemt.
    @Test
    fun `een bijlage van 25 MiB gaat door naar het magazijn`() {
        val groot = Base64.getEncoder().encodeToString(ByteArray(25 * 1024 * 1024))
        magazijnGeeft(aangenomen())

        given().header("Origin", eigen).header("X-Beheerportaal", "scherm").contentType(ContentType.JSON)
            .body("""{"ontvanger":{"type":"BSN","waarde":"$BSN"},"onderwerp":"o","inhoud":"i","bijlagen":[{"naam":"b","mimeType":"application/pdf","inhoud":"$groot"}]}""")
            .`when`().post(PAD).then().statusCode(201)

        magazijn.verify(1, postRequestedFor(urlEqualTo(NagebootstMagazijn.AANLEVERINGEN)).withRequestBody(matchingJsonPath("$.bijlagen[0].inhoud", equalTo(groot))))
    }

    @Test
    fun `iets anders dan JSON is een 415, en een Accept zonder JSON een 406`() {
        given().filter(alleenAntwoord).header("Origin", eigen).header("X-Beheerportaal", "scherm").contentType("text/plain").body(VERZOEK)
            .`when`().post(PAD).then().statusCode(415).body("type", is_("urn:fbs:fout:ongeldig-verzoek"))
        given().filter(alleenAntwoord).header("Origin", eigen).header("X-Beheerportaal", "scherm").contentType(ContentType.JSON).accept("text/html").body(VERZOEK)
            .`when`().post(PAD).then().statusCode(406).body("type", is_("urn:fbs:fout:ongeldig-verzoek"))
        nietGevraagd()
    }

    // --- wie het mag ---------------------------------------------------------------------------------

    @Test
    @TestSecurity(user = "bob", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER, Testrollen.MAGAZIJN_A_LOGBOEKINZAGE], augmentors = [Rolvertaling::class, MetToegangstoken::class])
    fun `zonder de rol beheerder is het een 403, en het magazijn krijgt geen vraag`() {
        leverAan().statusCode(403).body("type", is_("urn:fbs:fout:geen-toegang"))
        nietGevraagd()
    }

    @ParameterizedTest
    @ValueSource(strings = ["https://ander.rijksapps.nl", "http://localhost:1", "http://localhost", "null", "", "onzin", "ftp://localhost", "http://[", "http://localhost.kwaad.nl"])
    fun `een verzoek van een andere site is een 403`(origin: String) {
        leverAan(origin = origin).statusCode(403).body("type", is_("urn:fbs:fout:geen-toegang"))
        nietGevraagd()
    }

    @Test
    fun `zonder Origin of zonder eigen header is het een 403`() {
        leverAan(origin = null).statusCode(403)
        leverAan(header = null).statusCode(403)
        leverAan(header = "").statusCode(403)
        leverAan(header = "anders").statusCode(403)
        nietGevraagd()
    }

    @Test
    fun `de log zegt aan welke eis het verzoek niet voldeed, op een regel`() {
        val log = Logvanger().use { logvanger ->
            leverAan(header = null)
            leverAan(origin = "https://ander.rijksapps.nl")
            logvanger.tekst()
        }

        assertTrue("X-Beheerportaal ontbreekt" in log, log)
        assertTrue("Origin 'https://ander.rijksapps.nl' hoort niet bij" in log, log)
    }

    @ParameterizedTest
    @CsvSource(
        "portaal.example,     https://portaal.example",
        "portaal.example:443, https://portaal.example",
        "Portaal.Example,     https://portaal.example",
        "portaal.example:8443,https://portaal.example:8443",
    )
    fun `achter een ingress die TLS termineert, telt het adres waarop gevraagd is`(host: String, origin: String) {
        magazijnGeeft(aangenomen())

        given().header("Host", host).header("Origin", origin).header("X-Beheerportaal", "scherm").contentType(ContentType.JSON).body(VERZOEK)
            .`when`().post(PAD).then().statusCode(201)
    }

    // --- weigeren ------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(
        "400, ongeldig-verzoek", "409, conflict", "413, ongeldig-verzoek",
    )
    fun `weigert het magazijn, dan komt zijn reden door`(status: Int, code: String) {
        magazijnGeeft(probleem(status, code, "BSN voldoet niet aan elfproef"))

        leverAan().statusCode(status).body("type", is_("urn:fbs:fout:$code")).body("detail", is_("BSN voldoet niet aan elfproef"))
    }

    @Test
    fun `is het magazijn tijdelijk niet beschikbaar, dan is het een 503`() {
        magazijnGeeft(probleem(503, "tijdelijk-niet-beschikbaar", "x"))

        leverAan().statusCode(503).body("type", is_("urn:fbs:fout:tijdelijk-niet-beschikbaar"))
    }

    @ParameterizedTest
    @CsvSource("401, configuratie-mismatch", "403, configuratie-mismatch", "404, keten-fout", "500, keten-fout")
    fun `elk ander foutantwoord is een 502 zonder de tekst van het magazijn`(status: Int, code: String) {
        magazijnGeeft(probleem(status, "interne-fout", "tekst-van-het-magazijn"))

        leverAan().statusCode(502).body("type", is_("urn:fbs:fout:$code")).body(not(containsString("tekst-van-het-magazijn")))
    }

    @ParameterizedTest
    @CsvSource(
        "urn:uuid:9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11, urn:uuid:9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11",
        "urn:bsn:999993653, onbekend",
        "urn:uuid:9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11 999993653, onbekend",
    )
    fun `het foutnummer van het magazijn staat in de log, en niets anders uit dat veld`(instance: String, verwacht: String) {
        magazijnGeeft(aResponse().withStatus(500).withHeader("Content-Type", "application/problem+json").withBody("""{"instance": "$instance"}"""))

        val log = Logvanger().use { logvanger ->
            leverAan().statusCode(502)
            logvanger.tekst()
        }

        assertTrue("HTTP 500, foutnummer $verwacht" in log, log)
        assertFalse(BSN in log, log)
    }

    // Een proxy ertussen: van zijn antwoord is niet zeker dat het magazijn niets aannam.
    @ParameterizedTest
    @ValueSource(strings = ["", "<html>", "null", "[]", """{"detail": "van een proxy"}""", """{"type": "urn:fbs:fout:tijdelijk-niet-beschikbaar"}"""])
    fun `een 503 die niet van het magazijn komt, is een 502`(body: String) {
        magazijnGeeft(aResponse().withStatus(503).withHeader("Content-Type", "application/json").withBody(body))

        leverAan().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "null", "{}", """{"berichtId": "9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11"}""", "geen json"])
    fun `een onvolledig antwoord is een 502`(body: String) {
        magazijnGeeft(aResponse().withStatus(201).withHeader("Content-Type", "application/json").withBody(body))

        leverAan().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    fun `antwoordt het magazijn niet op tijd, dan is het een 502`() {
        magazijnGeeft(aangenomen().withFixedDelay(1500))

        leverAan().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["""{"onderwerp": "o", "inhoud": "i"}""", """{"ontvanger": {"type": "BSN", "waarde": "123"}, "onderwerp": "o", "inhoud": "i"}""", "{", "null"])
    fun `een verzoek dat niet klopt, bereikt het magazijn niet`(body: String) {
        leverAan(body).statusCode(400).body("type", is_("urn:fbs:fout:ongeldig-verzoek"))
        nietGevraagd()
    }

    // --- persoonsgegevens ----------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(ints = [201, 400, 403, 500])
    fun `de ontvanger, de tekst en het token komen niet in de log`(status: Int) {
        magazijnGeeft(if (status == 201) aangenomen() else probleem(status, "ongeldig-verzoek", "reden"))

        val log = Logvanger().use { logvanger ->
            leverAan().statusCode(if (status in listOf(201, 400)) status else 502)
            logvanger.tekst()
        }

        for (geheim in listOf(BSN, "Tekst van het bericht", TOKEN_VAN_BEHEERDER, WachtrijProfiel.TOKEN)) assertFalse(geheim in log, log)
    }

    // De root staat open, dus dit vindt ook een categorie die een nieuwe Quarkus-versie toevoegt.
    @Test
    fun `alleen vastgezette categorieën citeren een kapotte body`() {
        val waarde = "99999365x"

        val bronnen = Logvanger(open = ALLES).use { logvanger ->
            listOf(
                """{"ontvanger": "BSN:$waarde"}""",
                """{"ontvanger": {"type": "$waarde", "waarde": "$BSN"}, "onderwerp": "o", "inhoud": "i"}""",
                """{"ontvanger": x$waarde}""",
            ).forEach { leverAan(it).statusCode(400).body(not(containsString(waarde))) }
            logvanger.bronnenVan(herkenbareDelen(waarde))
        }

        assertTrue(bronnen.isNotEmpty(), "de canary lokt niets uit en bewijst dus niets")
        assertTrue(QUARKUS_REST_MET_INVOER.containsAll(bronnen), "ongeklemde categorieën citeren de invoer: ${bronnen - QUARKUS_REST_MET_INVOER.toSet()}")
    }

    private fun probleem(status: Int, code: String, detail: String) = aResponse().withStatus(status)
        .withHeader("Content-Type", "application/problem+json")
        .withBody("""{"type": "urn:fbs:fout:$code", "title": "x", "status": $status, "detail": "$detail"}""")

    private companion object {
        const val PAD = "/api/v1/aanleveringen"
        const val BSN = "999993653"
        const val VERZOEK = Magazijnantwoorden.AANLEVERING_KAAL
        const val SPEC = "openapi/beheerconsole-api.yaml"

        val contract = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl(SPEC).build())

        /** Voor verzoeken die met opzet ongeldig zijn: alleen het antwoord hoeft te kloppen. */
        val alleenAntwoord = OpenApiValidationFilter(
            OpenApiInteractionValidator.createForSpecificationUrl(SPEC)
                .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
                .build(),
        )
    }
}
