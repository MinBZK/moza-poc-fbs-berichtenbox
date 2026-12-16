package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.oidc.server.OidcWireMock
import io.quarkus.test.oidc.server.OidcWiremockTestResource
import io.restassured.RestAssured.given
import io.restassured.response.Response
import io.smallrye.jwt.build.Jwt
import org.eclipse.microprofile.config.ConfigProvider
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI
import java.net.URLDecoder

/**
 * De configuratie van prod: web-app, PKCE, nonce, Secure-cookies, het vaste terugkeerpad. Alleen
 * adres, client en geheim komen uit dit profiel, omdat ze in prod uit de omgeving komen.
 */
class AlsInProd : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        "quarkus.oidc.tenant-enabled" to "true",
        "quarkus.oidc.auth-server-url" to "\${keycloak.url}/realms/quarkus/",
        "quarkus.oidc.client-id" to CLIENT,
        "quarkus.oidc.credentials.secret" to "geheim-van-de-client-van-minstens-32-tekens",
    )

    companion object {
        const val CLIENT = "beheerportaal"
    }
}

/**
 * De authorization-code-flow zoals een browser hem doorloopt, tegen een nagebootste Keycloak. Het
 * token-endpoint geeft hier een ID-token zonder rollen en een access token met de rollen in
 * `realm_access`, zoals Keycloak: zo faalt de test als de app de rollen op de verkeerde plek zoekt.
 */
@QuarkusTest
@QuarkusTestResource(OidcWiremockTestResource::class, restrictToAnnotatedClass = true)
@TestProfile(AlsInProd::class)
class InloggenInDeBrowserTest {

    @OidcWireMock
    lateinit var keycloak: WireMockServer

    private val issuer: String by lazy {
        given().get(ConfigProvider.getConfig().getValue("keycloak.url", String::class.java) + "/realms/quarkus/.well-known/openid-configuration")
            .then().statusCode(200).extract().path("issuer")
    }

    private fun parameters(uri: String): Map<String, String> =
        URI(uri).rawQuery.split('&').associate { deel ->
            val (sleutel, waarde) = deel.split('=', limit = 2)

            sleutel to URLDecoder.decode(waarde, Charsets.UTF_8)
        }

    private fun naarKeycloak(pad: String): Response =
        given().redirects().follow(false).`when`().get(pad).then().statusCode(302).extract().response()

    @ParameterizedTest
    @ValueSource(strings = ["/", "/meldingen", "/api/v1/ik", "/api/v1/meldingen", "/uitloggen"])
    fun `zonder sessie naar Keycloak, met PKCE, nonce en het vaste terugkeerpad`(pad: String) {
        val naar = parameters(naarKeycloak(pad).header("Location"))

        assertEquals("code", naar["response_type"])
        assertEquals(AlsInProd.CLIENT, naar["client_id"])
        assertEquals("S256", naar["code_challenge_method"])
        assertNotNull(naar["code_challenge"])
        assertNotNull(naar["nonce"])
        assertTrue(naar.getValue("redirect_uri").endsWith(":" + URI(naar.getValue("redirect_uri")).port + "/"), naar["redirect_uri"])
    }

    @Test
    fun `het state-cookie is Secure`() {
        val cookie = naarKeycloak("/api/v1/ik").headers().getValues("Set-Cookie").single { it.startsWith("q_auth") }

        assertTrue(cookie.contains("Secure"), cookie)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/q/health/ready", "/openapi.json", "/uitgelogd.html"])
    fun `open paden blijven open`(pad: String) {
        given().`when`().get(pad).then().statusCode(200)
    }

    @Test
    fun `een bearer-token telt niet, alleen de browser logt in`() {
        given().redirects().follow(false).auth().oauth2(token(listOf(Testrollen.STELSEL_BEHEERDER), "x"))
            .`when`().get("/api/v1/ik").then().statusCode(302)
    }

    @Test
    fun `na inloggen de rollen uit het access token`() {
        val naar = naarKeycloak("/api/v1/ik")
        val parameters = parameters(naar.header("Location"))
        val stateCookies = naar.detailedCookies.filter { it.name.startsWith("q_auth") }.associate { it.name to it.value }

        keycloak.stubFor(
            post(urlPathEqualTo("/auth/realms/quarkus/token")).willReturn(
                aResponse().withHeader("Content-Type", "application/json").withBody(
                    """{"id_token":"${idToken(parameters.getValue("nonce"))}",""" +
                        """"access_token":"${token(listOf(Testrollen.STELSEL_BEHEERDER, Testrollen.MAGAZIJN_A_MEEKIJKER), parameters.getValue("nonce"))}",""" +
                        """"refresh_token":"ververs","token_type":"Bearer","expires_in":300}""",
                ),
            ),
        )

        val terug = given().redirects().follow(false).cookies(stateCookies)
            .queryParam("code", "code-van-keycloak").queryParam("state", parameters.getValue("state"))
            .`when`().get("/").then().statusCode(302).extract().response()

        assertTrue(terug.header("Location").endsWith("/api/v1/ik"), terug.header("Location"))

        val sessie = terug.detailedCookies.filter { it.name.startsWith("q_session") }.associate { it.name to it.value }

        given().cookies(sessie).`when`().get("/api/v1/ik").then()
            .statusCode(200)
            .body("naam", equalTo("alice"))
            .body("rollen", containsInAnyOrder("beheerder", "meekijker"))
    }

    private fun idToken(nonce: String): String =
        Jwt.preferredUserName("alice").subject("alice").issuer(issuer).audience(AlsInProd.CLIENT)
            .claim("nonce", nonce).claim("azp", AlsInProd.CLIENT)
            .jws().keyId("1").sign("privateKey.jwk")

    private fun token(rollen: List<String>, nonce: String): String =
        Jwt.preferredUserName("alice").subject("alice").issuer(issuer).audience(AlsInProd.CLIENT)
            .claim("nonce", nonce).claim("azp", AlsInProd.CLIENT)
            .claim("realm_access", mapOf("roles" to rollen))
            .jws().keyId("1").sign("privateKey.jwk")
}
