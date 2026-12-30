package nl.rijksoverheid.moz.fbs.beheerconsole.logboek

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.equalToJson
import com.github.tomakehurst.wiremock.client.WireMock.okJson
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
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.NagebootstMagazijn
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.WachtrijProfiel
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI
import org.hamcrest.Matchers.equalTo as is_

@QuarkusTest
@TestProfile(WachtrijProfiel::class)
@TestSecurity(user = "alice", roles = [Testrollen.MAGAZIJN_A_BEHEERDER], augmentors = [Rolvertaling::class, MetToegangstoken::class])
class AfhandelenResourceTest {

    @TestHTTPResource("/")
    lateinit var portaal: URI

    private val magazijn = NagebootstMagazijn.server

    private val eigen get() = "http://${portaal.host}:${portaal.port}"

    @BeforeEach
    fun herstel() = magazijn.resetAll()

    private fun magazijnGeeft(antwoord: ResponseDefinitionBuilder) =
        magazijn.stubFor(post(urlEqualTo(NagebootstMagazijn.AFHANDELEN)).willReturn(antwoord))

    private fun handelAf(body: String = VERZOEK, origin: String = eigen, filter: OpenApiValidationFilter = alleenAntwoord): ValidatableResponse =
        given().filter(filter).header("Origin", origin).header("X-Beheerportaal", "scherm").contentType(ContentType.JSON).body(body)
            .`when`().post(PAD).then()

    private fun nietGevraagd() = magazijn.verify(0, postRequestedFor(anyUrl()))

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `het verzoek gaat met beide tokens naar het magazijn, en het antwoord komt terug`(al: Boolean) {
        magazijnGeeft(okJson("""{"wasAlAfgehandeld":$al}"""))

        handelAf(filter = contract).statusCode(200).body("wasAlAfgehandeld", is_(al))

        magazijn.verify(
            1,
            postRequestedFor(urlEqualTo(NagebootstMagazijn.AFHANDELEN))
                .withHeader("Authorization", equalTo("Bearer ${WachtrijProfiel.TOKEN}"))
                .withHeader("X-Beheerder-Token", equalTo(TOKEN_VAN_BEHEERDER))
                .withRequestBody(equalToJson(VERZOEK)),
        )
    }

    // De klasse zelf laat een meekijker toe, voor het lezen.
    @Test
    @TestSecurity(user = "bob", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER, Testrollen.MAGAZIJN_A_LOGBOEKINZAGE], augmentors = [Rolvertaling::class, MetToegangstoken::class])
    fun `zonder de rol beheerder is het een 403, en het magazijn krijgt geen vraag`() {
        handelAf().statusCode(403).body("type", is_("urn:fbs:fout:geen-toegang"))
        nietGevraagd()
    }

    @Test
    fun `een verzoek van een andere site is een 403`() {
        handelAf(origin = "https://ander.rijksapps.nl").statusCode(403).body("type", is_("urn:fbs:fout:geen-toegang"))
        nietGevraagd()
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "null", "{}", """{"id":null}""", """{"id":0}""", """{"id":"x"}""", """{"id":"12"}""", """{"id":12.9}""", """{"id":12.0}""", "geen json"])
    fun `zonder geldig nummer is het een 400, en het magazijn krijgt geen vraag`(body: String) {
        handelAf(body).statusCode(400).body("type", is_("urn:fbs:fout:ongeldig-verzoek"))
        nietGevraagd()
    }

    @Test
    fun `kent het magazijn het geval niet, dan is het een 400 zonder zijn tekst`() {
        magazijnGeeft(
            aResponse().withStatus(400).withHeader("Content-Type", "application/problem+json")
                .withBody("""{"type":"urn:fbs:fout:ongeldig-verzoek","detail":"tekst-van-het-magazijn"}"""),
        )

        handelAf().statusCode(400).body("type", is_("urn:fbs:fout:ongeldig-verzoek"))
            .body("detail", is_("Dit geval staat niet op de werklijst van het magazijn"))
    }

    @ParameterizedTest
    @CsvSource("400, keten-fout", "401, configuratie-mismatch", "403, configuratie-mismatch", "404, keten-fout", "500, keten-fout", "503, keten-fout")
    fun `een foutantwoord van het magazijn is een 502 zonder zijn tekst`(status: Int, code: String) {
        magazijnGeeft(aResponse().withStatus(status).withHeader("Content-Type", "application/problem+json").withBody("""{"detail":"tekst-van-het-magazijn"}"""))

        val log = Logvanger().use {
            handelAf().statusCode(502).body("type", is_("urn:fbs:fout:$code")).body(not(containsString("tekst-van-het-magazijn")))
            it.tekst()
        }

        // Weigert het magazijn, dan kan dat ook aan het token van de beheerder liggen; de log noemt beide instellingen.
        assertEquals(code == "configuratie-mismatch", "BEHEERPORTAAL_OIDC_ISSUER" in log, log)
        assertFalse(TOKEN_VAN_BEHEERDER in log)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "null", "{}", """{"wasAlAfgehandeld":null}""", "geen json"])
    fun `een antwoord zonder uitkomst is een 502`(body: String) {
        magazijnGeeft(okJson(body))

        handelAf().statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    fun `iets anders dan JSON is een 415, en iets anders terugvragen een 406`() {
        fun verzoek() = given().filter(alleenAntwoord).header("Origin", eigen).header("X-Beheerportaal", "scherm").body(VERZOEK)

        verzoek().contentType(ContentType.TEXT).`when`().post(PAD).then().statusCode(415)
        verzoek().contentType(ContentType.JSON).accept("text/csv").`when`().post(PAD).then().statusCode(406)
        nietGevraagd()
    }

    private companion object {
        const val PAD = "/api/v1/logboekafwijkingen/_afhandelen"
        const val VERZOEK = """{"id":12}"""
        const val SPEC = "openapi/beheerconsole-api.yaml"

        val contract = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl(SPEC).build())

        /** Voor een verzoek dat de spec bewust niet volgt: alleen het antwoord telt. */
        val alleenAntwoord = OpenApiValidationFilter(
            OpenApiInteractionValidator.createForSpecificationUrl(SPEC)
                .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
                .build(),
        )
    }
}
