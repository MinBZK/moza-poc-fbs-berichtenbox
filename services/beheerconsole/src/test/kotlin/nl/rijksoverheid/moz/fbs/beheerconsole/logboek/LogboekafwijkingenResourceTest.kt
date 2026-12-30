package nl.rijksoverheid.moz.fbs.beheerconsole.logboek

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnantwoorden
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.NagebootstMagazijn
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.WachtrijProfiel
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.hamcrest.Matchers.equalTo as is_

@QuarkusTest
@TestProfile(WachtrijProfiel::class)
@TestSecurity(user = "bob", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class LogboekafwijkingenResourceTest {

    private val magazijn = NagebootstMagazijn.server

    private val spec = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl("openapi/beheerconsole-api.yaml").build())

    /** Voor een verzoek dat de spec bewust niet volgt: alleen het antwoord telt. */
    private val alleenAntwoord = OpenApiValidationFilter(
        OpenApiInteractionValidator.createForSpecificationUrl("openapi/beheerconsole-api.yaml")
            .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
            .build(),
    )

    @BeforeEach
    fun herstel() = magazijn.resetAll()

    private fun lees(antwoord: ResponseDefinitionBuilder, query: String = "?status=OPEN"): ValidatableResponse {
        magazijn.stubFor(get(urlPathEqualTo(NagebootstMagazijn.LOGBOEKAFWIJKINGEN)).willReturn(antwoord))

        return given().filter(spec).`when`().get("/api/v1/logboekafwijkingen$query").then()
    }

    @Test
    fun `zonder gevallen is de lijst leeg`() {
        lees(okJson(Magazijnantwoorden.GEEN_AFWIJKINGEN)).statusCode(200).body("afwijkingen", empty<Any>())
            .body("_links.self.href", is_("/api/v1/logboekafwijkingen?status=OPEN&page=0&pageSize=20"))
    }

    @Test
    fun `de gevallen komen door, gevraagd met het token en de pagina`() {
        lees(okJson(Magazijnantwoorden.AFWIJKINGEN), "?status=AFGEHANDELD&page=1&pageSize=2").statusCode(200)
            .body("afwijkingen.id", contains(9, 8))
            .body("afwijkingen.soort", contains("OPSLAG_ONZEKER", "WISSEN_ONTBREEKT"))
            .body("afwijkingen[0].opgetredenOp", is_("2026-12-24T09:02:00Z"))
            .body("afwijkingen[1].betreft", is_("wissen berichtId=0c1d2e3f-1111-4222-8333-444455556666"))
            .body("afwijkingen[0].containsKey('afgehandeldOp')", is_(false))
            .body("afwijkingen[1].afgehandeldOp", is_("2026-12-24T10:00:00Z"))
            .body("page", is_(1))
            .body("pageSize", is_(2))
            .body("totalElements", is_(4))
            .body("totalPages", is_(2))

        magazijn.verify(
            1,
            getRequestedFor(urlPathEqualTo(NagebootstMagazijn.LOGBOEKAFWIJKINGEN))
                .withHeader("Authorization", equalTo("Bearer ${WachtrijProfiel.TOKEN}"))
                .withQueryParam("status", equalTo("AFGEHANDELD"))
                .withQueryParam("page", equalTo("1"))
                .withQueryParam("pageSize", equalTo("2")),
        )
    }

    @Test
    @TestSecurity(user = "inzage", roles = [Testrollen.MAGAZIJN_A_LOGBOEKINZAGE], augmentors = [Rolvertaling::class])
    fun `alleen logboekinzage is niet genoeg, en het magazijn krijgt geen vraag`() {
        lees(okJson(Magazijnantwoorden.AFWIJKINGEN)).statusCode(403).body("type", is_("urn:fbs:fout:geen-toegang"))

        magazijn.verify(0, getRequestedFor(urlPathEqualTo(NagebootstMagazijn.LOGBOEKAFWIJKINGEN)))
    }

    @Test
    fun `een onbekende soort komt door als onbekend`() {
        val antwoord = """{"afwijkingen":[{"id":1,"opgetredenOp":"2026-12-24T09:00:00Z","soort":"NIEUW","betreft":"x"}],
            "page":0,"pageSize":20,"totalElements":1,"totalPages":1}"""

        lees(okJson(antwoord)).statusCode(200).body("afwijkingen[0].soort", is_("ONBEKEND"))
    }

    @ParameterizedTest
    @CsvSource("401,urn:fbs:fout:configuratie-mismatch", "404,urn:fbs:fout:keten-fout", "500,urn:fbs:fout:keten-fout")
    fun `een foutantwoord van het magazijn wordt een 502`(status: Int, type: String) {
        lees(aResponse().withStatus(status).withBody("inhoud-van-het-magazijn")).statusCode(502)
            .body("type", is_(type))
            .body(not(containsString("inhoud-van-het-magazijn")))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "null", "{}",
            """{"afwijkingen":[null],"page":0,"pageSize":20,"totalElements":1,"totalPages":1}""",
            """{"afwijkingen":[],"page":0,"pageSize":20,"totalPages":1}""",
            """{"afwijkingen":[{"id":1,"opgetredenOp":"2026-12-24T09:00:00Z","soort":"OPSLAG_ONZEKER"}],"page":0,"pageSize":20,"totalElements":1,"totalPages":1}""",
        ],
    )
    fun `een onvolledig antwoord wordt een 502`(body: String) {
        lees(okJson(body)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "?status=", "?status=open", "?status=OPEN&page=-1", "?status=OPEN&pageSize=0", "?status=OPEN&pageSize=101"])
    fun `zonder geldige status of paginering is het een 400`(query: String) {
        given().filter(alleenAntwoord).`when`().get("/api/v1/logboekafwijkingen$query").then().statusCode(400)
            .body("type", is_("urn:fbs:fout:ongeldig-verzoek"))

        magazijn.verify(0, getRequestedFor(urlPathEqualTo(NagebootstMagazijn.LOGBOEKAFWIJKINGEN)))
    }
}
