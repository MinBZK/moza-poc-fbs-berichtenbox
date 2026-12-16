package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import org.junit.jupiter.api.Test
import java.net.URL

/**
 * `GET /meldingen` tegen de spec, met een token ingesteld. De webhook staat op de beheerpoort en niet
 * in de spec; hij vult hier alleen de lijst.
 */
@QuarkusTest
@TestProfile(MeldingenProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.STELSEL_MEEKIJKER], augmentors = [Rolvertaling::class])
class MeldingenContractTest {

    private val specPad = "openapi/beheerconsole-api.yaml"

    private val streng = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl(specPad).build())

    private val alleenHetAntwoord = OpenApiValidationFilter(
        OpenApiInteractionValidator.createForSpecificationUrl(specPad)
            .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
            .build(),
    )

    @TestHTTPResource(value = "/meldingen", management = true)
    lateinit var webhook: URL

    private val bericht =
        """{"version":"4","status":"firing","receiver":"beheerconsole","alerts":[{"status":"firing",""" +
            """"labels":{"alertname":"X","severity":"warning"},"startsAt":"2026-11-30T12:00:00Z","fingerprint":"c0ffee"}]}"""

    @Test
    fun `de lijst met een melding en een hartslag volgt de spec`() {
        val hartslag = bericht.replace("\"X\"", "\"Watchdog\"").replace("c0ffee", "beef")

        listOf(bericht, hartslag).forEach {
            given().contentType("application/json").header("Authorization", "Bearer ${MeldingenResourceTest.TOKEN}")
                .body(it).`when`().post(webhook).then().statusCode(204)
        }

        given().filter(streng).`when`().get("/api/v1/meldingen").then().statusCode(200)
    }

    @Test
    fun `een 406 op de lijst volgt de spec`() {
        given().filter(alleenHetAntwoord).header("Accept", "application/xml").`when`().get("/api/v1/meldingen").then().statusCode(406)
    }
}
