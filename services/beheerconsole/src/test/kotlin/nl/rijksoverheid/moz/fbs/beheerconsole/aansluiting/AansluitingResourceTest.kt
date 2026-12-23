package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.StelselProfiel
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.StubStelselregister
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.Testketen
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.time.Instant

class AansluitingProfiel : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> =
        StelselProfiel().configOverrides + mapOf(Portaal.SLEUTEL to Portaal.MAGAZIJN)
}

@QuarkusTest
@TestProfile(AansluitingProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class AansluitingResourceTest {

    private val spec = OpenApiValidationFilter("openapi/beheerconsole-api.yaml")

    private fun registerGeeft(keten: Testketen, organisaties: List<Triple<String, String, String>>) {
        StubStelselregister.antwoord = { keten.document(Instant.now(), organisaties = organisaties) }
    }

    private fun aansluiting() = given().filter(spec).`when`().get("/api/v1/aansluiting").then()

    @AfterEach
    fun herstel() {
        StubStelselregister.antwoord = { error("geen antwoord ingesteld") }
    }

    @ParameterizedTest
    @MethodSource("metEigenMagazijn")
    fun `alleen de eigen inschrijving komt terug, waar hij ook staat`(organisaties: List<Triple<String, String, String>>) {
        registerGeeft(Testketen.geldig, organisaties)

        aansluiting()
            .statusCode(200)
            .header("API-Version", "0.1.0")
            .body("oin", equalTo(Testrollen.MAGAZIJN_A))
            .body("verificatie.status", equalTo("GELDIG"))
            .body("inschrijving.naam", equalTo("Eigen"))
            .body("inschrijving.magazijnUrl", equalTo("https://eigen.example/"))
            .body("document.omgeving", equalTo(Testketen.OMGEVING))
            .body("document.geldigTot", notNullValue())
            .body("_links.self.href", equalTo("/api/v1/aansluiting"))
            .body(not(containsString("Ander")))
            .body(not(containsString(ANDER.first)))
    }

    @ParameterizedTest
    @MethodSource("zonderEigenMagazijn")
    fun `staat het magazijn er niet in, dan ontbreekt de inschrijving`(organisaties: List<Triple<String, String, String>>) {
        registerGeeft(Testketen.geldig, organisaties)

        aansluiting()
            .statusCode(200)
            .body("verificatie.status", equalTo("GELDIG"))
            .body("inschrijving", nullValue())
            .body("document.geldigTot", notNullValue())
            .body(not(containsString("Ander")))
    }

    @Test
    fun `een ongeldig document houdt de inschrijving, met de reden erbij`() {
        registerGeeft(Testketen.ander, listOf(EIGEN))

        aansluiting()
            .statusCode(200)
            .body("verificatie.status", equalTo("ONGELDIG"))
            .body("verificatie.reden", containsString("root"))
            .body("inschrijving.naam", equalTo("Eigen"))
    }

    @Test
    fun `een onleesbaar document geeft alleen de reden`() {
        StubStelselregister.antwoord = { "geen-jws" }

        aansluiting()
            .statusCode(200)
            .body("verificatie.status", equalTo("ONGELDIG"))
            .body("inschrijving", nullValue())
            .body("document", nullValue())
    }

    @ParameterizedTest
    @MethodSource("bronfouten")
    fun `geeft het stelselregister geen document, dan is het een ketenfout`(fout: RuntimeException) {
        StubStelselregister.antwoord = { throw fout }

        aansluiting().statusCode(502).contentType("application/problem+json").body("type", equalTo("urn:fbs:fout:keten-fout"))
    }

    @Test
    @TestSecurity(user = "ander-magazijn", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een beheerder van een ander magazijn komt er niet bij`() {
        aansluiting().statusCode(403).body("type", equalTo("urn:fbs:fout:geen-toegang"))
    }

    companion object {
        private val EIGEN = Triple(Testrollen.MAGAZIJN_A, "Eigen", "https://eigen.example/")
        private val ANDER = Triple(Testrollen.MAGAZIJN_B, "Ander", "https://ander.example/")

        @JvmStatic
        fun metEigenMagazijn() = listOf(listOf(EIGEN), listOf(EIGEN, ANDER), listOf(ANDER, EIGEN))

        @JvmStatic
        fun zonderEigenMagazijn() = listOf(emptyList(), listOf(ANDER))

        @JvmStatic
        fun bronfouten() = listOf(WebApplicationException(503), ProcessingException("geweigerd"))
    }
}
