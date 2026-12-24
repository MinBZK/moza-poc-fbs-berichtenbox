package nl.rijksoverheid.moz.fbs.beheerconsole.handelingen

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import io.quarkus.oidc.AccessTokenCredential
import io.quarkus.security.identity.AuthenticationRequestContext
import io.quarkus.security.identity.SecurityIdentity
import io.quarkus.security.identity.SecurityIdentityAugmentor
import io.quarkus.security.runtime.QuarkusSecurityIdentity
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import io.smallrye.mutiny.Uni
import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnantwoorden
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.NagebootstMagazijn
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.WachtrijProfiel
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.hamcrest.Matchers.equalTo as is_

private const val TOKEN_VAN_BEHEERDER = "kop.inhoud-van-de-beheerder.handtekening"

/** Zet het access token op de identiteit, zoals quarkus-oidc dat na het inloggen doet. */
@ApplicationScoped
class MetToegangstoken : SecurityIdentityAugmentor {
    override fun augment(identiteit: SecurityIdentity, context: AuthenticationRequestContext): Uni<SecurityIdentity> =
        Uni.createFrom().item(QuarkusSecurityIdentity.builder(identiteit).addCredential(AccessTokenCredential(TOKEN_VAN_BEHEERDER)).build())
}

@QuarkusTest
@TestProfile(WachtrijProfiel::class)
@TestSecurity(user = "alice", roles = [Testrollen.MAGAZIJN_A_BEHEERDER], augmentors = [Rolvertaling::class, MetToegangstoken::class])
class HandelingenResourceTest {

    private val magazijn = NagebootstMagazijn.server

    private val spec = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl("openapi/beheerconsole-api.yaml").build())

    @BeforeEach
    fun herstel() = magazijn.resetAll()

    private fun lees(antwoord: ResponseDefinitionBuilder, query: String = ""): ValidatableResponse {
        magazijn.stubFor(get(urlPathEqualTo(NagebootstMagazijn.HANDELINGEN)).willReturn(antwoord))

        return given().filter(spec).`when`().get("/api/v1/handelingen$query").then()
    }

    @Test
    fun `zonder handelingen is de lijst leeg`() {
        lees(okJson(Magazijnantwoorden.GEEN_HANDELINGEN)).statusCode(200).body("handelingen", empty<Any>())
            .body("_links.self.href", is_("/api/v1/handelingen?page=0&pageSize=20"))
    }

    @Test
    fun `de handelingen komen door, gevraagd met beide tokens en de pagina`() {
        lees(okJson(Magazijnantwoorden.HANDELINGEN), "?page=1&pageSize=3").statusCode(200)
            .body("handelingen.id", contains(9, 8, 7))
            .body("handelingen.uitkomst", contains("GESLAAGD", "MISLUKT", "BEGONNEN"))
            .body("handelingen[0].betreft", is_("9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11"))
            .body("handelingen[1].containsKey('betreft')", is_(false))
            .body("totalElements", is_(6))

        magazijn.verify(
            1,
            getRequestedFor(urlPathEqualTo(NagebootstMagazijn.HANDELINGEN))
                .withHeader("Authorization", equalTo("Bearer ${WachtrijProfiel.TOKEN}"))
                .withHeader("X-Beheerder-Token", equalTo(TOKEN_VAN_BEHEERDER))
                .withQueryParam("page", equalTo("1"))
                .withQueryParam("pageSize", equalTo("3")),
        )
    }

    @Test
    @TestSecurity(user = "inzage", roles = [Testrollen.MAGAZIJN_A_LOGBOEKINZAGE], augmentors = [Rolvertaling::class, MetToegangstoken::class])
    fun `ook logboekinzage opent het spoor`() {
        lees(okJson(Magazijnantwoorden.HANDELINGEN)).statusCode(200)
    }

    @Test
    @TestSecurity(user = "bob", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class, MetToegangstoken::class])
    fun `een meekijker ziet het spoor niet, en het magazijn krijgt geen vraag`() {
        lees(okJson(Magazijnantwoorden.HANDELINGEN)).statusCode(403).body("type", is_("urn:fbs:fout:geen-toegang"))

        magazijn.verify(0, getRequestedFor(urlPathEqualTo(NagebootstMagazijn.HANDELINGEN)))
    }

    @Test
    fun `een onbekende soort of uitkomst komt door als onbekend`() {
        val antwoord = """{"handelingen":[{"id":1,"begonnenOp":"2026-12-24T09:00:00Z","beheerder":"x","soort":"NIEUW","uitkomst":"NIEUW"}],
            "page":0,"pageSize":20,"totalElements":1,"totalPages":1}"""

        lees(okJson(antwoord)).statusCode(200).body("handelingen[0].soort", is_("ONBEKEND")).body("handelingen[0].uitkomst", is_("ONBEKEND"))
    }

    @ParameterizedTest
    @CsvSource("401,urn:fbs:fout:configuratie-mismatch", "403,urn:fbs:fout:configuratie-mismatch", "404,urn:fbs:fout:keten-fout", "500,urn:fbs:fout:keten-fout")
    fun `een foutantwoord van het magazijn wordt een 502, zonder token in het antwoord of de log`(status: Int, type: String) {
        val log = Logvanger().use { logvanger ->
            lees(aResponse().withStatus(status).withBody("inhoud-van-het-magazijn")).statusCode(502)
                .body("type", is_(type))
                .body(not(containsString("inhoud-van-het-magazijn")))
                .body(not(containsString(TOKEN_VAN_BEHEERDER)))
            logvanger.tekst()
        }

        assertTrue("Handelingen niet gelezen" in log, log)
        assertFalse(TOKEN_VAN_BEHEERDER in log, log)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "null", "{}",
            """{"handelingen":[null],"page":0,"pageSize":20,"totalElements":1,"totalPages":1}""",
            """{"handelingen":[],"page":0,"pageSize":20,"totalPages":1}""",
            """{"handelingen":[{"id":1,"begonnenOp":"2026-12-24T09:00:00Z","soort":"BERICHT_AANGELEVERD","uitkomst":"GESLAAGD"}],"page":0,"pageSize":20,"totalElements":1,"totalPages":1}""",
        ],
    )
    fun `een onvolledig antwoord wordt een 502`(body: String) {
        lees(okJson(body)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["?page=-1", "?pageSize=0", "?pageSize=101"])
    fun `ongeldige paginering is een 400`(query: String) {
        given().`when`().get("/api/v1/handelingen$query").then().statusCode(400)
    }
}
