package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import org.junit.jupiter.api.Test

/**
 * Elk antwoord van `/meldingen` tegen de spec, met een token ingesteld: zo kan ook de 401 ontstaan.
 * Waar het verzoek bewust buiten de spec valt, telt alleen het antwoord.
 */
@QuarkusTest
@TestProfile(MeldingenProfiel::class)
class MeldingenContractTest {

    private val specPad = "openapi/beheerconsole-api.yaml"

    private val streng = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl(specPad).build())

    private val alleenHetAntwoord = OpenApiValidationFilter(
        OpenApiInteractionValidator.createForSpecificationUrl(specPad)
            .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
            .build(),
    )

    private val bericht =
        """{"version":"4","status":"firing","receiver":"beheerconsole","alerts":[{"status":"firing",""" +
            """"labels":{"alertname":"X","severity":"warning"},"startsAt":"2026-11-30T12:00:00Z","fingerprint":"c0ffee"}]}"""

    @Test
    fun `een 401 volgt de spec, met de challenge`() {
        given().filter(streng).contentType("application/json").header("Authorization", "Bearer fout").body(bericht)
            .`when`().post("/api/v1/meldingen").then().statusCode(401)
    }

    @Test
    fun `een 204 en de lijst volgen de spec`() {
        given().filter(streng).contentType("application/json").header("Authorization", "Bearer ${MeldingenResourceTest.TOKEN}")
            .body(bericht).`when`().post("/api/v1/meldingen").then().statusCode(204)

        given().filter(streng).`when`().get("/api/v1/meldingen").then().statusCode(200)
    }

    @Test
    fun `een 400 voor een leeg element volgt de spec`() {
        given().filter(alleenHetAntwoord).contentType("application/json").header("Authorization", "Bearer ${MeldingenResourceTest.TOKEN}")
            .body("""{"version":"4","status":"firing","alerts":[null]}""").`when`().post("/api/v1/meldingen").then().statusCode(400)
    }

    @Test
    fun `een 406 op de lijst volgt de spec`() {
        given().filter(alleenHetAntwoord).header("Accept", "application/xml").`when`().get("/api/v1/meldingen").then().statusCode(406)
    }

    @Test
    fun `een 415 op een body die geen json is volgt de spec`() {
        given().filter(alleenHetAntwoord).contentType("text/plain").header("Authorization", "Bearer ${MeldingenResourceTest.TOKEN}")
            .body("tekst").`when`().post("/api/v1/meldingen").then().statusCode(415)
    }
}
