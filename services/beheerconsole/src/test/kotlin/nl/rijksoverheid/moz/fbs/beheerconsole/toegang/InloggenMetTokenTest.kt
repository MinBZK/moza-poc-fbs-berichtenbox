package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.oidc.server.OidcWireMock
import io.quarkus.test.oidc.server.OidcWiremockTestResource
import io.restassured.RestAssured.given
import io.smallrye.jwt.algorithm.SignatureAlgorithm
import io.smallrye.jwt.build.Jwt
import io.smallrye.jwt.util.KeyUtils
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import java.security.PrivateKey

/** Zet de tenant aan tegen `OidcWiremockTestResource`, als service met bearer-tokens. */
class MetNagebootsteKeycloak : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        "quarkus.oidc.tenant-enabled" to "true",
        "quarkus.oidc.application-type" to "service",
        "quarkus.oidc.auth-server-url" to "\${keycloak.url}/realms/quarkus/",
        "quarkus.oidc.client-id" to CLIENT,
        "quarkus.oidc.token.issuer" to ISSUER,
        // Met een geheim kan Quarkus introspecteren; de test op introspectie heeft het nodig.
        "quarkus.oidc.credentials.secret" to "geheim-van-de-client-van-minstens-32-tekens",
        // Uitloggen, PKCE, nonce, verversen en het vaste terugkeerpad horen bij de authorization-code-flow.
        "quarkus.oidc.logout.path" to "",
        "quarkus.oidc.authentication.redirect-path" to "",
        "quarkus.oidc.authentication.pkce-required" to "false",
        "quarkus.oidc.authentication.nonce-required" to "false",
        "quarkus.oidc.token.refresh-expired" to "false",
    )

    companion object {
        const val CLIENT = "beheerportaal"
        const val ISSUER = "https://server.example.com"
    }
}

/**
 * Tokens zoals Keycloak ze uitgeeft, tegen een nagebootste Keycloak: de realm-rollen in
 * `realm_access.roles`. Toetst wat `@TestSecurity` overslaat: dat de app de rollen op die plek leest,
 * en een token weigert dat niet van deze Keycloak is of niet klopt. Als bearer-token; de
 * authorization-code-flow zelf staat in [InloggenInDeBrowserTest].
 */
@QuarkusTest
@QuarkusTestResource(OidcWiremockTestResource::class, restrictToAnnotatedClass = true)
@TestProfile(MetNagebootsteKeycloak::class)
class InloggenMetTokenTest {

    @OidcWireMock
    lateinit var keycloak: WireMockServer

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
    fun `rollen in groups tellen niet, in Keycloak staan ze in realm_access`() {
        val alsGroep = Jwt.upn("bob").issuer(MetNagebootsteKeycloak.ISSUER).audience(MetNagebootsteKeycloak.CLIENT)
            .groups(setOf(Testrollen.STELSEL_BEHEERDER)).jws().keyId("1").sign("privateKey.jwk")

        given().auth().oauth2(alsGroep).`when`().get("/api/v1/ik").then()
            .statusCode(200)
            .body("naam", equalTo("bob"))
            .body("rollen", empty<Any>())
    }

    @Test
    fun `een rol zonder voorvoegsel opent niets`() {
        given().auth().oauth2(token(listOf("meekijker", "beheerder"))).`when`().get("/api/v1/meldingen").then().statusCode(403)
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

    @Test
    fun `een token met een onbekende sleutel wordt geweigerd zonder introspectie`() {
        val onbekend = Jwt.preferredUserName("alice").issuer(MetNagebootsteKeycloak.ISSUER).audience(MetNagebootsteKeycloak.CLIENT)
            .claim("realm_access", mapOf("roles" to listOf(Testrollen.STELSEL_BEHEERDER))).jws().keyId("onbekend").sign(KeyUtils.readSigningKey("privateKey.jwk", "1", SignatureAlgorithm.RS256) as PrivateKey)

        // Een Keycloak die het token wel kent: met introspectie zou het hier binnenkomen.
        keycloak.stubFor(
            post(urlPathMatching(".*introspect.*")).withMetadata(mapOf("test" to true)).willReturn(
                aResponse().withHeader("Content-Type", "application/json").withBody(
                    """{"active":true,"username":"alice","iss":"${MetNagebootsteKeycloak.ISSUER}","realm_access":{"roles":["${Testrollen.STELSEL_BEHEERDER}"]}}""",
                ),
            ),
        )

        try {
            given().auth().oauth2(onbekend).`when`().get("/api/v1/ik").then().statusCode(401)
            keycloak.verify(0, postRequestedFor(urlPathMatching(".*introspect.*")))
        } finally {
            keycloak.removeStubsByMetadata(matchingJsonPath("$.test"))
        }
    }

}
