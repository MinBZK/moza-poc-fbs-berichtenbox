package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.anyUrl
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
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
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import org.hamcrest.Matchers.equalTo as is_

/** Het doorgeefluik naar de FSC-manager, over HTTP. */
class NagebootstDoorgeefluik : QuarkusTestResourceLifecycleManager {

    override fun start(): Map<String, String> {
        server.start()

        return mapOf("quarkus.rest-client.contracten-doorgeefluik.url" to server.baseUrl())
    }

    override fun stop() = server.stop()

    companion object {
        val server = WireMockServer(options().dynamicPort())
    }
}

class ContractenProfiel : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        Portaal.SLEUTEL to Portaal.MAGAZIJN,
        "beheerconsole.magazijn.beheerportaal-token" to TOKEN,
        "quarkus.rest-client.contracten-doorgeefluik.read-timeout" to "500",
    )

    override fun testResources() = listOf(QuarkusTestProfile.TestResourceEntry(NagebootstDoorgeefluik::class.java))

    companion object {
        const val TOKEN = "testtoken-voor-de-beheerportaal-api-0123"
    }
}

@QuarkusTest
@TestProfile(ContractenProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class ContractenResourceTest {

    private val manager = NagebootstDoorgeefluik.server

    private val spec = OpenApiValidationFilter("openapi/beheerconsole-api.yaml")

    @BeforeEach
    fun herstel() = manager.resetAll()

    private fun lees(antwoord: ResponseDefinitionBuilder): ValidatableResponse {
        manager.stubFor(get(anyUrl()).willReturn(antwoord))

        return given().filter(spec).`when`().get("/api/v1/contracten").then()
    }

    // Het bestand is een antwoord van een echte OpenFSC-manager v2.5.2: een publicatie, een aangevraagde
    // verbinding, een ingetrokken contract, en een voorstel dat verliep voordat iemand tekende.
    @Test
    fun `het antwoord van een echte manager wordt een regel per afspraak`() {
        lees(okJson(Files.readString(Path.of("src/test/resources/fsc/contracten-openfsc-v2.5.2.json")))).statusCode(200)
            .body("ingericht", is_(true))
            .body("contracten.soort", is_(listOf("PUBLICATIE", "AANGEBODEN", "AFGENOMEN", "AFGENOMEN")))
            .body("contracten.dienst", is_(listOf("berichtenmagazijn", "berichtenmagazijn", "notificatie", "oude-dienst")))
            .body("contracten.partij", is_(List(4) { "00000000000000000010" }))
            .body("contracten[0].partijNaam", is_("directory"))
            .body("contracten[0].geldigTot", is_("2036-12-20T16:03:10Z"))
            .body("contracten[3].status", is_("INGETROKKEN"))
            .body("_links.self.href", is_("/api/v1/contracten"))

        manager.verify(
            1,
            getRequestedFor(urlPathEqualTo("/v1/contracts"))
                .withQueryParam("limit", equalTo("1000"))
                .withHeader("Authorization", equalTo("Bearer ${ContractenProfiel.TOKEN}")),
        )
    }

    @Test
    fun `een manager zonder contracten geeft een lege lijst`() {
        lees(okJson("""{"contracts":[],"pagination":{"next_cursor":""}}""")).statusCode(200)
            .body("ingericht", is_(true))
            .body("contracten", empty<Any>())
    }

    @ParameterizedTest
    @CsvSource("401,urn:fbs:fout:configuratie-mismatch", "404,urn:fbs:fout:keten-fout", "503,urn:fbs:fout:keten-fout")
    fun `een foutantwoord wordt een 502 zonder de inhoud ervan`(status: Int, type: String) {
        lees(aResponse().withStatus(status).withBody("inhoud-van-de-manager")).statusCode(502)
            .body("type", is_(type))
            .body(not(containsString("inhoud-van-de-manager")))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "null", "{}", """{"contracts":null}""", """{"contracts":[null]}""", """{"contracts":[{}]}""", "<html>"])
    fun `een onvolledig antwoord wordt een 502`(body: String) {
        lees(okJson(body)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    @Test
    fun `een manager die niet antwoordt, houdt het scherm niet vast`() {
        lees(okJson("{}").withFixedDelay(3000)).statusCode(502).body("type", is_("urn:fbs:fout:keten-fout"))
    }

    // Meer dan dit past niet in één antwoord, en wat ontbreekt kan juist het verlopen contract zijn.
    @Test
    fun `een lijst die afgekapt kan zijn, wordt een 502`() {
        val anders = """{"peers":["00000001823288444000"]}"""

        lees(okJson("""{"contracts":[${List(999) { anders }.joinToString()}]}""")).statusCode(200).body("contracten", empty<Any>())
        lees(okJson("""{"contracts":[${List(1000) { anders }.joinToString()}]}""")).statusCode(502)
    }

    @Test
    @TestSecurity(user = "ander", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een rol bij een ander magazijn geeft geen toegang`() {
        lees(okJson("""{"contracts":[]}""")).statusCode(403)
    }
}
