package nl.rijksoverheid.moz.fbs.berichtenmagazijn.validatie

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.http.Fault
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Afhankelijkheidmeting
import nl.rijksoverheid.moz.fbs.common.profiel.PartijRequest
import nl.rijksoverheid.moz.fbs.common.profiel.Profiel404Duiding
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielAanroep
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielNietGevonden
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceClient
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** Met de echte REST-client: welke exceptie die gooit, bepaalt wat het dashboard als oorzaak toont. */
@QuarkusTest
@TestProfile(WireMockProfielServiceTestProfile::class)
@QuarkusTestResource(WireMockProfielServiceResource::class)
class ProfielserviceMetingTest {

    @Inject
    @RestClient
    lateinit var client: ProfielServiceClient

    @Inject
    lateinit var registry: MeterRegistry

    private val wireMock get() = WireMockProfielServiceResource.server!!

    @BeforeEach
    fun resetStubs() {
        wireMock.resetAll()
    }

    @Test
    fun `een 404 zonder profiel telt als geslaagd en blijft voor de aanroeper leesbaar`() {
        antwoord(
            aResponse().withStatus(404)
                .withHeader("Content-Type", "application/problem+json")
                .withBody("""{"title":"Partij niet gevonden","status":404}"""),
        )

        val fout = assertThrows(WebApplicationException::class.java) { roepAan("geen", "geen") }

        assertEquals(Profiel404Duiding.PartijZonderProfiel, ProfielNietGevonden.duidRespons(fout.response))
    }

    @Test
    fun `een 404 van iets anders ligt aan de koppeling`() {
        antwoord(aResponse().withStatus(404).withBody("404 page not found"))

        assertThrows(WebApplicationException::class.java) { roepAan("koppeling", "http_fout") }
    }

    @Test
    fun `een foutcode van de outway ligt aan de koppeling`() {
        antwoord(aResponse().withStatus(400).withHeader("Fsc-Error-Code", "UNKNOWN_GRANT_HASH_IN_HEADER"))

        assertThrows(WebApplicationException::class.java) { roepAan("koppeling", "fsc_fout") }
    }

    @Test
    fun `onleesbare JSON ligt aan de dienst`() {
        antwoord(aResponse().withHeader("Content-Type", "application/json").withBody("{geen json"))

        assertThrows(RuntimeException::class.java) { roepAan("dienst", "onleesbaar") }
    }

    @Test
    fun `een verbroken antwoord ligt aan de dienst`() {
        antwoord(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))

        assertThrows(RuntimeException::class.java) { roepAan("dienst", "netwerkfout") }
    }

    @Test
    fun `een afgekapt antwoord ligt aan de dienst`() {
        antwoord(aResponse().withStatus(200).withFault(Fault.MALFORMED_RESPONSE_CHUNK))

        assertThrows(RuntimeException::class.java) { roepAan("dienst", "netwerkfout") }
    }

    // De client geeft dan `null` terug, ondanks zijn type; zonder controle telde dat als geslaagd.
    @ParameterizedTest
    @CsvSource("204, ", "200, ", "200, null")
    fun `een leeg antwoord ligt aan de dienst`(status: Int, body: String?) {
        antwoord(aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body.orEmpty()))

        assertThrows(ProcessingException::class.java) { roepAan("dienst", "onleesbaar") }
    }

    @Test
    fun `een webpagina in plaats van JSON ligt aan de dienst`() {
        antwoord(aResponse().withHeader("Content-Type", "text/html").withBody("<html></html>"))

        assertThrows(RuntimeException::class.java) { roepAan("dienst", "onleesbaar") }
    }

    @Test
    fun `een omleiding ligt aan het ingestelde adres`() {
        antwoord(aResponse().withStatus(302).withHeader("Location", "http://localhost:1/"))

        assertThrows(RuntimeException::class.java) { roepAan("koppeling", "http_fout") }
    }

    @Test
    fun `een storing bij de Profiel-service laat het magazijn gereed`() {
        antwoord(aResponse().withStatus(503))

        repeat(3) {
            assertThrows(WebApplicationException::class.java) { roepAan("dienst", "http_fout") }
        }

        given().`when`().get("/q/health/ready").then().statusCode(200)
    }

    private fun antwoord(antwoord: ResponseDefinitionBuilder) {
        wireMock.stubFor(post(urlEqualTo("/api/profielservice/v1/partij")).willReturn(antwoord))
    }

    /** Roept de dienst aan en eist dat precies deze reeks met één omhooggaat. */
    private fun roepAan(kant: String, oorzaak: String) {
        val vooraf = tellingen()

        try {
            ProfielAanroep.haalPartij(client, PartijRequest("BSN", "999993653"))
        } finally {
            val verschil = tellingen().filter { (reeks, aantal) -> aantal != vooraf[reeks] }

            assertEquals(mapOf((kant to oorzaak) to vooraf.getValue(kant to oorzaak) + 1), verschil)
        }
    }

    private fun tellingen(): Map<Pair<String?, String?>, Long> =
        registry.find(Afhankelijkheidmeting.METER)
            .tag("afhankelijkheid", Afhankelijkheidmeting.PROFIELSERVICE)
            .timers()
            .associate { (it.id.getTag("kant") to it.id.getTag("oorzaak")) to it.count() }
}
