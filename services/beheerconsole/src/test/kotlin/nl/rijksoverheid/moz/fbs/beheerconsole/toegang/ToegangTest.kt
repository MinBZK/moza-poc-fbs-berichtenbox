package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Het stelselportaal: welke rol wat opent. Het magazijnportaal staat in `MagazijnportaalTest`. */
@QuarkusTest
class ToegangTest {

    private val spec = OpenApiValidationFilter(OpenApiInteractionValidator.createForSpecificationUrl("openapi/beheerconsole-api.yaml").build())

    @Test
    @TestSecurity(user = "zonder-rol", roles = [], augmentors = [Rolvertaling::class])
    fun `zonder rol geen toegang, als problem+json`() {
        given().`when`().get("/api/v1/meldingen").then()
            .statusCode(403)
            .contentType("application/problem+json")
            .header("API-Version", "0.3.0")
            .body("type", equalTo("urn:fbs:fout:geen-toegang"))
            .body("status", equalTo(403))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/v1/stelsel", "/api/v1/meldingen"])
    @TestSecurity(user = "ander-magazijn", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een rol van een magazijn geeft niets in het stelselportaal`(pad: String) {
        given().`when`().get(pad).then().statusCode(403).body("type", equalTo("urn:fbs:fout:geen-toegang"))
    }

    @Test
    @TestSecurity(user = "logboek", roles = [Testrollen.STELSEL_LOGBOEKINZAGE], augmentors = [Rolvertaling::class])
    fun `logboekinzage alleen opent de toestand niet`() {
        given().`when`().get("/api/v1/meldingen").then().statusCode(403)
    }

    @Test
    @TestSecurity(user = "beheer", roles = [Testrollen.STELSEL_BEHEERDER], augmentors = [Rolvertaling::class])
    fun `een beheerder kijkt ook mee`() {
        given().`when`().get("/api/v1/meldingen").then().statusCode(200)
    }

    @Test
    @TestSecurity(user = "zonder-rol", roles = ["uma_authorization"], augmentors = [Rolvertaling::class])
    fun `ik zonder rol geeft de naam en een lege lijst`() {
        given().`when`().get("/api/v1/ik").then()
            .statusCode(200)
            .header("API-Version", "0.3.0")
            .body("naam", equalTo("zonder-rol"))
            .body("rollen", empty<Any>())
            .body("containsKey('oin')", equalTo(false))
    }

    @Test
    @TestSecurity(
        user = "alle",
        roles = [Testrollen.STELSEL_BEHEERDER, Testrollen.STELSEL_LOGBOEKINZAGE, Testrollen.MAGAZIJN_A_MEEKIJKER],
        augmentors = [Rolvertaling::class],
    )
    fun `ik met meer rollen geeft alleen die van dit portaal`() {
        given().`when`().get("/api/v1/ik").then()
            .statusCode(200)
            .body("rollen", containsInAnyOrder("meekijker", "beheerder", "logboekinzage"))
    }

    @Test
    @TestSecurity(user = "tikfout", roles = [Testrollen.STELSEL_MEEKIJKER, "stelsel-logboekinzge", "Stelsel-beheerder"], augmentors = [Rolvertaling::class])
    fun `een tikfout in een rol van dit portaal komt in de log, ook naast een geldige rol`() {
        val log = Logvanger().use { logvanger ->
            given().`when`().get("/api/v1/ik").then().statusCode(200).body("rollen", contains("meekijker"))
            logvanger.tekst()
        }

        assertTrue(log.contains("niet gelden: [Stelsel-beheerder, stelsel-logboekinzge]"), log)
    }

    @Test
    @TestSecurity(user = "ook-magazijn", roles = [Testrollen.STELSEL_MEEKIJKER, Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een rol voor een ander portaal naast een geldige komt niet in de log`() {
        val log = Logvanger().use { logvanger ->
            given().`when`().get("/api/v1/ik").then().statusCode(200)
            logvanger.tekst()
        }

        assertFalse(log.contains("niet gelden"), log)
    }

    @Test
    @TestSecurity(user = "alleen-magazijn", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `zonder geldige rol komt een rol voor een ander portaal wel in de log`() {
        val log = Logvanger().use { logvanger ->
            given().`when`().get("/api/v1/ik").then().statusCode(200).body("rollen", empty<Any>())
            logvanger.tekst()
        }

        assertTrue(log.contains("niet gelden: [${Testrollen.MAGAZIJN_A_MEEKIJKER}]"), log)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/v1/ik", "/api/v1/meldingen", "/api/v1/stelsel", "/", "/meldingen"])
    fun `zonder inloggen geen toegang`(pad: String) {
        given().redirects().follow(false).`when`().get(pad).then().statusCode(401)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/openapi.json", "/api/v1/openapi.json", "/q/health/ready", "/q/health/live"])
    fun `health en de spec zijn open`(pad: String) {
        given().`when`().get(pad).then().statusCode(200)
    }

    @Test
    @TestSecurity(user = "kaal", roles = ["meekijker", "beheerder", "logboekinzage"], augmentors = [Rolvertaling::class])
    fun `een rol zonder voorvoegsel opent niets`() {
        given().`when`().get("/api/v1/meldingen").then().statusCode(403)
        given().`when`().get("/api/v1/ik").then().statusCode(200).body("rollen", empty<Any>())
    }

    @Test
    fun `security txt vraagt geen inloggen, het pad is open`() {
        given().`when`().get("/.well-known/security.txt").then().statusCode(404)
    }

    @Test
    fun `de pagina na uitloggen is open`() {
        given().`when`().get("/uitgelogd.html").then().statusCode(200).body(containsString("Je bent uitgelogd"))
    }

    @Test
    @TestSecurity(user = "zonder-rol", roles = [], augmentors = [Rolvertaling::class])
    fun `de 403 volgt de spec`() {
        given().filter(spec).`when`().get("/api/v1/meldingen").then().statusCode(403)
        given().filter(spec).`when`().get("/api/v1/stelsel").then().statusCode(403)
    }

    @Test
    @TestSecurity(user = "zonder-rol", roles = [], augmentors = [Rolvertaling::class])
    fun `ik zonder rol volgt de spec`() {
        given().filter(spec).`when`().get("/api/v1/ik").then().statusCode(200)
    }

    @Test
    @TestSecurity(user = "beheer", roles = [Testrollen.STELSEL_BEHEERDER, Testrollen.STELSEL_LOGBOEKINZAGE], augmentors = [Rolvertaling::class])
    fun `ik met rollen volgt de spec`() {
        given().filter(spec).`when`().get("/api/v1/ik").then().statusCode(200)
    }
}
