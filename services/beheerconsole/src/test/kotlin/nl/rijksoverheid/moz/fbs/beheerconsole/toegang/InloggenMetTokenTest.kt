package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.oidc.server.OidcWiremockTestResource
import io.restassured.RestAssured.given
import io.smallrye.jwt.build.Jwt
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

/**
 * Tegen een nagebootste Keycloak, met tokens zoals Keycloak ze uitgeeft: de realm-rollen in
 * `realm_access.roles` van het access token. Toetst wat `@TestSecurity` overslaat: dat de app de
 * rollen op die plek leest, en een token weigert dat niet voor hem is. Als bearer-token, omdat de
 * code-flow van de browser in een test niet na te spelen is; de controle van het token is dezelfde.
 */
class MetNagebootsteKeycloak : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        "quarkus.oidc.tenant-enabled" to "true",
        "quarkus.oidc.application-type" to "service",
        "quarkus.oidc.auth-server-url" to "\${keycloak.url}/realms/quarkus/",
        "quarkus.oidc.client-id" to CLIENT,
        "quarkus.oidc.token.audience" to CLIENT,
        "quarkus.oidc.token.issuer" to ISSUER,
        // Uitloggen bestaat alleen bij de flow van de browser.
        "quarkus.oidc.logout.path" to "",
    )

    companion object {
        const val CLIENT = "beheerportaal"
        const val ISSUER = "https://server.example.com"
    }
}

@QuarkusTest
@QuarkusTestResource(OidcWiremockTestResource::class, restrictToAnnotatedClass = true)
@TestProfile(MetNagebootsteKeycloak::class)
class InloggenMetTokenTest {

    private fun token(rollen: List<String>, audience: String = MetNagebootsteKeycloak.CLIENT, issuer: String = MetNagebootsteKeycloak.ISSUER): String =
        Jwt.preferredUserName("alice")
            .issuer(issuer)
            .audience(audience)
            .claim("realm_access", mapOf("roles" to rollen))
            .jws().keyId("1")
            .sign("privateKey.jwk")

    @Test
    fun `de rollen uit realm_access, vertaald voor dit portaal`() {
        given().auth().oauth2(token(listOf(Testrollen.STELSEL_BEHEERDER, Testrollen.MAGAZIJN_A_MEEKIJKER, "offline_access")))
            .`when`().get("/api/v1/ik").then()
            .statusCode(200)
            .body("naam", equalTo("alice"))
            .body("rollen", containsInAnyOrder("beheerder", "meekijker"))
    }

    @Test
    fun `rollen in groups tellen ook, zoals bij een realm met de scope microprofile-jwt`() {
        val alsGroep = Jwt.upn("bob").issuer(MetNagebootsteKeycloak.ISSUER).audience(MetNagebootsteKeycloak.CLIENT)
            .groups(setOf(Testrollen.STELSEL_LOGBOEKINZAGE, Testrollen.MAGAZIJN_A_MEEKIJKER)).jws().keyId("1").sign("privateKey.jwk")

        given().auth().oauth2(alsGroep).`when`().get("/api/v1/ik").then()
            .statusCode(200)
            .body("naam", equalTo("bob"))
            .body("rollen", contains("logboekinzage"))
    }

    @Test
    fun `zonder rollen in het token een lege lijst`() {
        given().auth().oauth2(token(emptyList())).`when`().get("/api/v1/ik").then().statusCode(200).body("rollen", empty<Any>())
    }

    @Test
    fun `met de rol opent het scherm, zonder niet`() {
        given().auth().oauth2(token(listOf(Testrollen.STELSEL_MEEKIJKER))).`when`().get("/api/v1/meldingen").then().statusCode(200)
        given().auth().oauth2(token(listOf(Testrollen.MAGAZIJN_A_MEEKIJKER))).`when`().get("/api/v1/meldingen").then().statusCode(403)
    }

    @Test
    fun `een token voor een andere client wordt geweigerd`() {
        given().auth().oauth2(token(listOf(Testrollen.STELSEL_BEHEERDER), audience = "democonsole"))
            .`when`().get("/api/v1/ik").then().statusCode(401)
    }

    @Test
    fun `een token van een andere uitgever wordt geweigerd`() {
        given().auth().oauth2(token(listOf(Testrollen.STELSEL_BEHEERDER), issuer = "https://elders.example.com"))
            .`when`().get("/api/v1/ik").then().statusCode(401)
    }

    @Test
    fun `een vervalst token wordt geweigerd`() {
        val echt = token(listOf(Testrollen.STELSEL_MEEKIJKER))
        val delen = echt.split('.')
        val vervalst = delen[0] + "." + token(listOf(Testrollen.STELSEL_BEHEERDER)).split('.')[1] + "." + delen[2]

        given().auth().oauth2(vervalst).`when`().get("/api/v1/ik").then().statusCode(401)
    }
}
