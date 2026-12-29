package nl.rijksoverheid.moz.fbs.beheerconsole.wissen

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.NagebootstePrometheus
import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.PrometheusProfiel
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.readText
import org.hamcrest.Matchers.equalTo as is_

@QuarkusTest
@TestProfile(PrometheusProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class WissenResourceTest {

    private val prometheus = NagebootstePrometheus.server

    @BeforeEach
    fun herstel() = prometheus.resetAll()

    private fun lees(antwoord: ResponseDefinitionBuilder): ValidatableResponse {
        prometheus.stubFor(get(urlPathEqualTo("/api/v1/query")).willReturn(antwoord))

        return given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml")).`when`().get("/api/v1/wissen").then()
    }

    private fun antwoord(vararg metingen: Pair<String, String>) = okJson(
        metingen.joinToString(prefix = """{"status":"success","data":{"resultType":"vector","result":[""", postfix = "]}}") { (labels, waarde) ->
            """{"metric":{$labels},"value":[1766570400.123,"$waarde"]}"""
        },
    )

    @Test
    fun `de stand en de cijfers komen uit de meetgegevens`() {
        val ronde = Instant.now().epochSecond - 3600

        lees(
            antwoord(
                """"meting":"gemeten"""" to "1",
                """"meting":"ronde"""" to "$ronde",
                """"meting":"geslaagd"""" to "0",
                """"meting":"wachtend"""" to "2",
                """"meting":"achterstand"""" to "90000",
                """"meting":"gewist"""" to "7",
                """"meting":"fouten","soort":"wissen"""" to "1",
            ),
        ).statusCode(200)
            .body("ingericht", is_(true))
            .body("stand", is_("FOUTEN"))
            .body("laatsteRondeOp", is_(Instant.ofEpochSecond(ronde).toString()))
            .body("containsKey('laatsteGeslaagdeRondeOp')", is_(false))
            .body("aantalWachtend", is_(2))
            .body("achterstandSeconden", is_(90000))
            .body("aantalGewist", is_(7))
            .body("fouten.soort", contains("wissen"))
            .body("dashboardUrl", startsWith("https://grafana.example/d/fbs-berichtenmagazijn?"))
            .body("_links.self.href", is_("/api/v1/wissen"))
    }

    @Test
    fun `een ronde van 37 uur geleden is een stilstand`() {
        val ronde = Instant.now().epochSecond - 37 * 3600

        lees(
            antwoord(
                """"meting":"gemeten"""" to "1",
                """"meting":"ronde"""" to "$ronde",
                """"meting":"geslaagd"""" to "$ronde",
                """"meting":"wachtend"""" to "0",
                """"meting":"achterstand"""" to "0",
                """"meting":"gewist"""" to "7",
                """"meting":"fouten","soort":"wissen"""" to "0",
            ),
        ).statusCode(200).body("stand", is_("STAAT_STIL"))
    }

    // Promtool rekent daar na wat de vraag betekent, dus het moet dezelfde vraag zijn.
    @Test
    fun `de toets in beheer rekent deze vraag na, voor het eigen magazijn in de eigen omgeving`() {
        lees(antwoord()).statusCode(200)
            .body("stand", is_("GEEN_MEETGEGEVENS"))
            .body("containsKey('fouten')", is_(false))

        val vraag = prometheus.findAll(getRequestedFor(anyUrl())).single().queryParameter("query").firstValue()
        val inToets = vraag.replace("te\\\\\\\"st", "test").replace(Testrollen.MAGAZIJN_A, "1")

        assertTrue("'$inToets'" in Path.of("../../beheer/meldingen/toetsen.yml").readText(), inToets)
    }

    @ParameterizedTest
    @CsvSource("401,urn:fbs:fout:configuratie-mismatch", "503,urn:fbs:fout:keten-fout")
    fun `een foutantwoord van Prometheus wordt een 502`(status: Int, type: String) {
        lees(aResponse().withStatus(status)).statusCode(502).body("type", is_(type))
    }

    @Test
    fun `een halve set cijfers wordt een 502`() {
        lees(antwoord(""""meting":"gemeten"""" to "1")).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    fun `een verkeerd mediatype geeft een 406`() {
        val alleenAntwoord = OpenApiValidationFilter(
            OpenApiInteractionValidator.createForSpecificationUrl("openapi/beheerconsole-api.yaml")
                .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
                .build(),
        )

        given().filter(alleenAntwoord).accept("application/xml").`when`().get("/api/v1/wissen").then().statusCode(406)
    }

    @Test
    @TestSecurity(user = "zonder-rol", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een rol bij een ander magazijn opent het scherm niet`() {
        lees(antwoord()).statusCode(403)
        prometheus.verify(0, getRequestedFor(anyUrl()))
    }
}
