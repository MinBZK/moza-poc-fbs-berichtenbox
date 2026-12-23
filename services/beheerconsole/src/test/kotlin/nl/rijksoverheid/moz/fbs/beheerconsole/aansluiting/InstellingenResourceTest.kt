package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import com.atlassian.oai.validator.OpenApiInteractionValidator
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
@TestSecurity(user = "testgebruiker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class InstellingenResourceTest {

    private val magazijn = NagebootstMagazijn.server

    private val spec = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl("openapi/beheerconsole-api.yaml").build())

    @BeforeEach
    fun herstel() = magazijn.resetAll()

    private fun lees(antwoord: ResponseDefinitionBuilder): ValidatableResponse {
        magazijn.stubFor(get(urlPathEqualTo(NagebootstMagazijn.INSTELLINGEN)).willReturn(antwoord))

        return given().filter(spec).`when`().get("/api/v1/instellingen").then()
    }

    @Test
    fun `zonder meldingen is de lijst leeg`() {
        lees(okJson(Magazijnantwoorden.GEEN_MELDINGEN)).statusCode(200)
            .body("meldingen", empty<Any>())
            .body("_links.self.href", is_("/api/v1/instellingen"))
    }

    @Test
    fun `de meldingen komen door zoals het magazijn ze geeft, gevraagd met het token`() {
        lees(okJson(Magazijnantwoorden.MELDINGEN)).statusCode(200)
            .body("meldingen.code", contains("OUTBOUND_TLS_DISABLED", "BEHEERPOORT_TOKEN_TE_KORT"))
            .body("meldingen.soort", contains("ONVEILIG", "ONVOLLEDIG"))
            .body("meldingen.instelling", contains("FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT", "BEHEERPOORT_EXTRA_TOKEN"))

        magazijn.verify(
            1,
            getRequestedFor(urlPathEqualTo(NagebootstMagazijn.INSTELLINGEN))
                .withHeader("Authorization", equalTo("Bearer ${WachtrijProfiel.TOKEN}")),
        )
    }

    @Test
    fun `een onbekende soort telt als onveilig, en een onbekende code komt door`() {
        lees(okJson("""{"meldingen":[{"code":"NIEUW","soort":"NIEUW","instelling":"FBS_NIEUW"}]}""")).statusCode(200)
            .body("meldingen.code", contains("NIEUW"))
            .body("meldingen.soort", contains("ONVEILIG"))
    }

    @ParameterizedTest
    @CsvSource("401,urn:fbs:fout:configuratie-mismatch", "404,urn:fbs:fout:keten-fout", "500,urn:fbs:fout:keten-fout")
    fun `een foutantwoord van het magazijn wordt een 502`(status: Int, type: String) {
        lees(aResponse().withStatus(status).withBody("inhoud-van-het-magazijn")).statusCode(502)
            .body("type", is_(type))
            .body(not(containsString("inhoud-van-het-magazijn")))
    }

    // Een onvolledig antwoord mag niet lezen als "alles is veilig".
    @ParameterizedTest
    @ValueSource(strings = ["", "null", "{}", """{"meldingen":null}""", """{"meldingen":[null]}""", """{"meldingen":[{"code":"X","soort":"ONVEILIG"}]}""", """{"meldingen":[{"code":"X","instelling":"Y"}]}"""])
    fun `een onvolledig antwoord wordt een 502`(body: String) {
        lees(okJson(body)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    @TestSecurity(user = "ander", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een rol bij een ander magazijn geeft geen toegang`() {
        lees(okJson(Magazijnantwoorden.MELDINGEN)).statusCode(403)
    }
}
