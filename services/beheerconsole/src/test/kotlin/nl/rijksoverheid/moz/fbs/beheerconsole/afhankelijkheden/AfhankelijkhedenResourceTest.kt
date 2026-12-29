package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.containing
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import com.github.tomakehurst.wiremock.http.Fault
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.hamcrest.Matchers.equalTo as is_
import java.nio.file.Path
import kotlin.io.path.readText

/** Prometheus over HTTP, zodat ook te zien is wat er van de vraag aankomt. */
class NagebootstePrometheus : QuarkusTestResourceLifecycleManager {

    override fun start(): Map<String, String> {
        server.start()

        return mapOf("quarkus.rest-client.prometheus.url" to server.baseUrl())
    }

    override fun stop() = server.stop()

    companion object {
        val server = WireMockServer(options().dynamicPort())
    }
}

class PrometheusProfiel : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        Portaal.SLEUTEL to Portaal.MAGAZIJN,
        "beheerconsole.grafana-url" to "https://grafana.example",
        "fbs.meetgegevens.omgeving" to "te\\\"st",
        "quarkus.rest-client.prometheus.read-timeout" to "3000",
    )

    override fun testResources() = listOf(QuarkusTestProfile.TestResourceEntry(NagebootstePrometheus::class.java))
}

@QuarkusTest
@TestProfile(PrometheusProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class AfhankelijkhedenResourceTest {

    private val prometheus = NagebootstePrometheus.server

    @BeforeEach
    fun herstel() = prometheus.resetAll()

    /** Prometheus geeft op beide vragen [antwoord], of op de vraag naar de laatste keer iets anders. */
    private fun lees(antwoord: ResponseDefinitionBuilder, laatst: ResponseDefinitionBuilder = antwoord): ValidatableResponse {
        prometheus.stubFor(get(urlPathEqualTo(PAD)).willReturn(antwoord))
        prometheus.stubFor(get(urlPathEqualTo(PAD)).withQueryParam("query", containing("max_over_time")).willReturn(laatst))

        return given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml")).`when`().get("/api/v1/afhankelijkheden").then()
    }

    private fun antwoord(vararg reeksen: String) =
        okJson("""{"status":"success","data":{"resultType":"vector","result":[${reeksen.joinToString()}]}}""")

    private fun reeks(dienst: String, kant: String, oorzaak: String, aantal: String) =
        """{"metric":{"afhankelijkheid":"$dienst","kant":"$kant","oorzaak":"$oorzaak"},"value":[1766570400.123,"$aantal"]}"""

    @Test
    fun `de stand per dienst komt uit de meetgegevens`() {
        lees(
            antwoord(
                reeks("profielservice", "geen", "geen", "0"),
                reeks("profielservice", "dienst", "timeout", "4.2"),
                reeks("aanmeld", "geen", "geen", "12"),
                reeks("notificatie", "geen", "geen", "0"),
            ),
        ).statusCode(200)
            .body("ingericht", is_(true))
            .body("afhankelijkheden.naam", contains("aanmeld", "notificatie", "profielservice"))
            .body("afhankelijkheden.stand", contains("BEREIKBAAR", "GEEN_AANROEPEN", "STORING_BIJ_DIENST"))
            .body("afhankelijkheden[2].oorzaak", is_("timeout"))
            .body("dashboardUrl", is_("https://grafana.example/d/fbs-berichtenmagazijn?var-omgeving=te%5C%22st&var-magazijn=${Testrollen.MAGAZIJN_A}"))
            .body("_links.self.href", is_("/api/v1/afhankelijkheden"))
    }

    @Test
    fun `de vraag gaat alleen over het eigen magazijn in de eigen omgeving`() {
        lees(antwoord()).statusCode(200).body("ingericht", is_(true)).body("afhankelijkheden", empty<Any>())

        prometheus.verify(2, getRequestedFor(anyUrl()))
        prometheus.verify(
            1,
            getRequestedFor(anyUrl()).withQueryParam(
                "query",
                equalTo(
                    "max by (afhankelijkheid, kant, oorzaak) (max_over_time((time() * " +
                        "(last_over_time($REEKS[15m]) != bool last_over_time($REEKS[15m] offset 30s)) * " +
                        "(last_over_time($REEKS[15m]) > bool 0))[15m:30s]))",
                ),
            ),
        )
        prometheus.verify(
            1,
            getRequestedFor(anyUrl()).withQueryParam(
                "query",
                equalTo(
                    "sum by (afhankelijkheid, kant, oorzaak) (increase($REEKS[15m])) " +
                        "and sum by (afhankelijkheid, kant, oorzaak) (last_over_time($REEKS[2m])) " +
                        "or sum by (afhankelijkheid, kant, oorzaak) (last_over_time($REEKS[2m])) * 0",
                ),
            ),
        )
    }

    @Test
    fun `mislukte de laatste aanroep, dan heet de dienst niet bereikbaar`() {
        lees(
            antwoord(reeks("profielservice", "geen", "geen", "97"), reeks("profielservice", "dienst", "timeout", "3")),
            laatst = antwoord(reeks("profielservice", "geen", "geen", "1766570000"), reeks("profielservice", "dienst", "timeout", "1766570060")),
        ).statusCode(200)
            .body("afhankelijkheden.stand", contains("STORING_BIJ_DIENST"))
            .body("afhankelijkheden[0].percentageMislukt", is_(3))
            .body("afhankelijkheden[0].oorzaak", is_("timeout"))
    }

    // Zonder dat antwoord is niet bekend of de dienst nu bereikbaar is.
    @Test
    fun `ook een fout op alleen de tweede vraag wordt een 502`() {
        lees(antwoord(EEN_REEKS), laatst = aResponse().withStatus(503)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @ParameterizedTest
    @CsvSource("400,urn:fbs:fout:keten-fout", "401,urn:fbs:fout:configuratie-mismatch", "503,urn:fbs:fout:keten-fout")
    fun `een foutantwoord van Prometheus wordt een 502, zonder zijn tekst`(status: Int, type: String) {
        lees(aResponse().withStatus(status).withBody("inhoud-van-prometheus")).statusCode(502)
            .body("type", is_(type))
            .body(not(containsString("inhoud-van-prometheus")))
    }

    // Een onvolledig antwoord mag niet lezen als "er zijn geen meetgegevens".
    @ParameterizedTest
    @MethodSource("onbruikbaar")
    fun `een onbruikbaar antwoord wordt een 502`(body: String) {
        lees(okJson(body)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout")).body(not(containsString("geheime-waarschuwing")))
    }

    // Promtool rekent daar na wat de vraag betekent, dus het moet dezelfde vraag zijn.
    @Test
    fun `de toets in beheer rekent beide vragen na`() {
        lees(antwoord()).statusCode(200)

        val vragen = prometheus.findAll(getRequestedFor(urlPathEqualTo(PAD))).map {
            it.queryParameter("query").firstValue().replace("te\\\\\\\"st", "test").replace(Testrollen.MAGAZIJN_A, "1")
        }

        val toetsen = Path.of("../../beheer/meldingen/toetsen.yml").readText()

        assertEquals(2, vragen.size)
        assertEquals(emptyList<String>(), vragen.filterNot { "'$it'" in toetsen })
    }

    @Test
    fun `een verkeerd mediatype geeft een 406`() {
        val alleenAntwoord = OpenApiValidationFilter(
            OpenApiInteractionValidator.createForSpecificationUrl("openapi/beheerconsole-api.yaml")
                .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
                .build(),
        )

        given().filter(alleenAntwoord).accept("application/xml").`when`().get("/api/v1/afhankelijkheden").then().statusCode(406)
    }

    @Test
    fun `een Prometheus die niet antwoordt wordt een 502`() {
        lees(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
        lees(aResponse().withFixedDelay(TE_LAAT)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    @TestSecurity(user = "zonder-rol", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `zonder rol bij dit magazijn volgt een 403 en gaat er geen vraag uit`() {
        lees(antwoord()).statusCode(403)

        prometheus.verify(0, getRequestedFor(anyUrl()))
    }

    companion object {
        const val PAD = "/api/v1/query"

        const val TE_LAAT = 4000

        const val REEKS = "fbs_afhankelijkheid_aanroep_seconds_count" +
            "{dienst=\"berichtenmagazijn\", omgeving=\"te\\\\\\\"st\", magazijn=\"${Testrollen.MAGAZIJN_A}\"}"

        const val EEN_REEKS =
            """{"metric":{"afhankelijkheid":"aanmeld","kant":"geen","oorzaak":"geen"},"value":[1766570400.123,"3"]}"""

        @JvmStatic
        fun onbruikbaar() = listOf(
            "",
            "null",
            "{}",
            "<html>",
            """{"status":"success","data":null}""",
            """{"status":"success","data":{"resultType":"vector","result":null}}""",
            """{"status":"success","data":{"resultType":"vector","result":[null]}}""",
            """{"status":"success","data":{"resultType":"vector","result":[{"metric":{}}]}}""",
            """{"status":"error","data":{"resultType":"vector","result":[$EEN_REEKS]}}""",
            """{"data":{"resultType":"vector","result":[$EEN_REEKS]}}""",
            """{"status":"success","data":{"resultType":"matrix","result":[]}}""",
            """{"status":"success","warnings":["geheime-waarschuwing"],"data":{"resultType":"vector","result":[$EEN_REEKS]}}""",
        )
    }
}
