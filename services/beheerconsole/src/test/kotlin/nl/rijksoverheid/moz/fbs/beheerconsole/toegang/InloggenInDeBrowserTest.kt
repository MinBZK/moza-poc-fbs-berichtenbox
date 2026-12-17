package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.containing
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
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
import nl.rijksoverheid.moz.fbs.testhulp.ALLES
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.QUARKUS_OIDC_MET_TOKEN
import org.eclipse.microprofile.config.ConfigProvider
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI
import java.net.URLDecoder
import java.util.logging.Level

/**
 * De configuratie van prod: web-app, PKCE, nonce, Secure-cookies, het vaste terugkeerpad, verversen,
 * uitloggen. Alleen adres, client en geheim komen uit dit profiel, omdat ze in prod uit de omgeving
 * komen, en de https-redirect, omdat die in `application.properties` alleen onder `%prod` staat.
 */
class AlsInProd : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        "quarkus.oidc.tenant-enabled" to "true",
        "quarkus.oidc.auth-server-url" to "\${keycloak.url}/realms/quarkus/",
        "quarkus.oidc.client-id" to CLIENT,
        "quarkus.oidc.credentials.secret" to "geheim-van-de-client-van-minstens-32-tekens",
        "quarkus.oidc.authentication.force-redirect-https-scheme" to "true",
    )

    companion object {
        const val CLIENT = "beheerportaal"
    }
}

/**
 * De authorization-code-flow zoals een browser hem doorloopt, tegen een nagebootste Keycloak. Het
 * token-endpoint geeft hier wat Keycloak geeft: een ID-token zonder rollen, en een access token met de
 * rollen in `realm_access`, met `aud=account` en zonder nonce. Zo faalt de test als de app de rollen
 * op de verkeerde plek zoekt.
 */
@QuarkusTest
@QuarkusTestResource(OidcWiremockTestResource::class, restrictToAnnotatedClass = true)
@TestProfile(AlsInProd::class)
class InloggenInDeBrowserTest {

    @OidcWireMock
    lateinit var keycloak: WireMockServer

    private val discovery by lazy {
        given().get(ConfigProvider.getConfig().getValue("keycloak.url", String::class.java) + "/realms/quarkus/.well-known/openid-configuration")
            .then().statusCode(200).extract().jsonPath()
    }

    private val issuer: String by lazy { discovery.getString("issuer") }

    @AfterEach
    fun ruimStubsOp() {
        keycloak.removeStubsByMetadata(matchingJsonPath("$.test"))
    }

    private fun parameters(uri: String): Map<String, String> =
        URI(uri).rawQuery.split('&').associate { deel ->
            val (sleutel, waarde) = deel.split('=', limit = 2)

            sleutel to URLDecoder.decode(waarde, Charsets.UTF_8)
        }

    private fun naarKeycloak(pad: String): Response =
        given().redirects().follow(false).`when`().get(pad).then().statusCode(302).extract().response()

    private fun cookies(antwoord: Response, voorvoegsel: String): Map<String, String> =
        antwoord.detailedCookies.filter { it.name.startsWith(voorvoegsel) }.associate { it.name to it.value }

    private fun tokenAntwoord(idToken: String, accessToken: String, refreshToken: String = "ververs", geldig: Int = 300): String =
        """{"id_token":"$idToken","access_token":"$accessToken","refresh_token":"$refreshToken","token_type":"Bearer","expires_in":$geldig}"""

    private fun stubToken(grant: String, body: String, status: Int = 200) {
        keycloak.stubFor(
            post(urlPathEqualTo(TOKEN_PAD)).withRequestBody(containing("grant_type=$grant")).withMetadata(mapOf("test" to true))
                .willReturn(aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(body)),
        )
    }

    /** Doorloopt de flow tot het terugkomen; geeft het antwoord van de app op de callback. */
    private fun terugVanKeycloak(tokens: (nonce: String) -> String): Response {
        val naar = naarKeycloak("/api/v1/ik")
        val parameters = parameters(naar.header("Location"))

        stubToken("authorization_code", tokens(parameters.getValue("nonce")))

        return given().redirects().follow(false).cookies(cookies(naar, "q_auth"))
            .queryParam("code", "code-van-keycloak").queryParam("state", parameters.getValue("state"))
            .`when`().get("/").then().extract().response()
    }

    private fun ingelogd(rollen: List<String>, geldig: Long = 300, refreshToken: String = "ververs"): Map<String, String> {
        val terug = terugVanKeycloak { nonce -> tokenAntwoord(idToken(nonce, geldig = geldig), accessToken(rollen, geldig), refreshToken, geldig.toInt()) }

        assertEquals(302, terug.statusCode, terug.body.asString())

        return cookies(terug, "q_session")
    }

    @ParameterizedTest
    @ValueSource(strings = ["/", "/meldingen", "/api/v1/ik", "/api/v1/meldingen", "/uitloggen"])
    fun `zonder sessie naar Keycloak, met PKCE, nonce en het vaste https-terugkeerpad`(pad: String) {
        val naar = parameters(naarKeycloak(pad).header("Location"))

        assertEquals("code", naar["response_type"])
        assertEquals(AlsInProd.CLIENT, naar["client_id"])
        assertEquals("S256", naar["code_challenge_method"])
        assertNotNull(naar["code_challenge"])
        assertNotNull(naar["nonce"])

        val terug = URI(naar.getValue("redirect_uri"))

        assertEquals("https", terug.scheme, naar["redirect_uri"])
        assertEquals("/", terug.path, naar["redirect_uri"])
    }

    @Test
    fun `het state-cookie is Secure`() {
        val cookie = naarKeycloak("/api/v1/ik").headers().getValues("Set-Cookie").single { it.startsWith("q_auth") }

        assertTrue(cookie.contains("Secure"), cookie)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/q/health/ready", "/openapi.json", "/uitgelogd.html"])
    fun `open paden blijven open`(pad: String) {
        given().redirects().follow(false).`when`().get(pad).then().statusCode(200)
    }

    @Test
    fun `een bearer-token telt niet, alleen de browser logt in`() {
        given().redirects().follow(false).auth().oauth2(accessToken(listOf(Testrollen.STELSEL_BEHEERDER)))
            .`when`().get("/api/v1/ik").then().statusCode(302)
    }

    @Test
    fun `na inloggen de rollen uit het access token, en de code_verifier is meegestuurd`() {
        val sessie = ingelogd(listOf(Testrollen.STELSEL_BEHEERDER, Testrollen.MAGAZIJN_A_MEEKIJKER))

        given().cookies(sessie).`when`().get("/api/v1/ik").then()
            .statusCode(200)
            .body("naam", equalTo(NAAM))
            .body("rollen", containsInAnyOrder("beheerder", "meekijker"))

        keycloak.verify(postRequestedFor(urlPathEqualTo(TOKEN_PAD)).withRequestBody(containing("code_verifier=")))
    }

    @Test
    fun `het sessiecookie is Secure, HttpOnly, Lax, en leeft tot het verversen`() {
        val terug = terugVanKeycloak { nonce -> tokenAntwoord(idToken(nonce), accessToken(listOf(Testrollen.STELSEL_MEEKIJKER))) }
        val cookie = terug.headers().getValues("Set-Cookie").first { it.startsWith("q_session") }
        val leeftijd = Regex("Max-Age=(\\d+)").find(cookie)?.groupValues?.get(1)?.toLong() ?: error(cookie)

        assertTrue(cookie.contains("Secure") && cookie.contains("HTTPOnly", ignoreCase = true) && cookie.contains("SameSite=Lax"), cookie)
        assertTrue(leeftijd >= 300 + 1800, "Max-Age $leeftijd: korter dan token plus session-age-extension")
    }

    @Test
    fun `uitloggen met sessie gaat langs Keycloak naar de open pagina, en laat de browser het sessiecookie wissen`() {
        val sessie = ingelogd(listOf(Testrollen.STELSEL_MEEKIJKER))

        val uit = given().redirects().follow(false).cookies(sessie).`when`().get("/uitloggen").then().statusCode(302).extract().response()
        val naar = uit.header("Location")
        val parameters = parameters(naar)

        assertTrue(naar.startsWith(discovery.getString("end_session_endpoint")), naar)
        assertTrue(parameters.getValue("post_logout_redirect_uri").startsWith("https://"), naar)
        assertTrue(parameters.getValue("post_logout_redirect_uri").endsWith("/uitgelogd.html"), naar)
        assertNotNull(parameters["id_token_hint"])
        assertTrue(uit.headers().getValues("Set-Cookie").any { it.startsWith("q_session") && it.contains("Max-Age=0") }, uit.headers().toString())
    }

    @Test
    fun `een verlopen ID-token wordt ververst, met de rollen van het nieuwe token`() {
        val sessie = ingelogd(listOf(Testrollen.STELSEL_BEHEERDER), geldig = GELDIG_S, refreshToken = "rt-1")

        stubToken("refresh_token", tokenAntwoord(idToken(null), accessToken(listOf(Testrollen.STELSEL_MEEKIJKER))))
        Thread.sleep(VERLOPEN_MS)

        given().cookies(sessie).`when`().get("/api/v1/ik").then().statusCode(200).body("rollen", contains("meekijker"))
        keycloak.verify(postRequestedFor(urlPathEqualTo(TOKEN_PAD)).withRequestBody(containing("refresh_token=rt-1")))
    }

    @Test
    fun `weigert Keycloak het verversen, dan opnieuw inloggen`() {
        val sessie = ingelogd(listOf(Testrollen.STELSEL_BEHEERDER), geldig = GELDIG_S, refreshToken = "rt-geweigerd")

        stubToken("refresh_token", """{"error":"invalid_grant"}""", status = 400)
        Thread.sleep(VERLOPEN_MS)

        val log = Logvanger().use { logvanger ->
            given().redirects().follow(false).cookies(sessie).`when`().get("/api/v1/ik").then().statusCode(302)
            logvanger.tekst()
        }

        keycloak.verify(postRequestedFor(urlPathEqualTo(TOKEN_PAD)).withRequestBody(containing("refresh_token=rt-geweigerd")))
        // Het gewone einde van een sessie, geen mislukte inlog.
        assertTrue(log.contains("Sessie niet verlengd"), log)
        assertFalse(log.contains("Inloggen mislukt"), log)
    }

    @Test
    fun `een vals sessiecookie geeft één regel zonder spoor en zonder foutcode van Keycloak`() {
        val regels = Logvanger().use { logvanger ->
            given().redirects().follow(false).cookie("q_session", "rommel").queryParam("error", "access_denied")
                .`when`().get("/api/v1/ik").then().extract().statusCode()

            logvanger.regels().filter { it.loggerName == InloggenMislukt::class.java.name }
        }

        val melding = regels.single { it.level.intValue() >= Level.WARNING.intValue() }

        // Zonder inloggen te herhalen: een spoor per verzoek vervuilt de log.
        assertNull(melding.thrown, "spoor op ${melding.level}")
        assertTrue(regels.any { it.thrown != null && it.level.intValue() < Level.INFO.intValue() }, "het spoor ontbreekt op DEBUG")
        // Alleen de terugkeer van Keycloak heeft een foutcode van Keycloak; hier gaf de aanroeper hem mee.
        assertFalse(melding.message.contains("Keycloak") || melding.parameters.orEmpty().any { "$it" == "access_denied" }, melding.message)
    }

    @Test
    fun `inloggen, de app gebruiken en uitloggen meldt geen mislukking`() {
        val log = Logvanger().use { logvanger ->
            val sessie = ingelogd(listOf(Testrollen.STELSEL_MEEKIJKER))

            given().cookies(sessie).`when`().get("/api/v1/ik").then().statusCode(200)
            given().redirects().follow(false).cookies(sessie).`when`().get("/uitloggen").then().statusCode(302)
            logvanger.tekst()
        }

        assertFalse(log.contains("Inloggen mislukt"), log)
    }

    @ParameterizedTest
    @CsvSource("access_denied, access_denied", "login_required, login_required", "'geweigerd voor $NAAM', onbekend", "Access_Denied, onbekend")
    fun `komt Keycloak terug met een fout, dan staat alleen een bekende OAuth-foutcode in de log`(error: String, inDeLog: String) {
        val naar = naarKeycloak("/api/v1/ik")
        val state = parameters(naar.header("Location")).getValue("state")

        val (status, log, bronnen) = Logvanger(open = ALLES).use { logvanger ->
            val status = given().redirects().follow(false).cookies(cookies(naar, "q_auth"))
                .queryParam("error", error).queryParam("error_description", "geweigerd voor $NAAM")
                .queryParam("state", state)
                .`when`().get("/").then().extract().statusCode()

            Triple(status, logvanger.tekst(), logvanger.bronnenVan(listOf(NAAM)))
        }

        assertEquals(401, status)
        assertTrue(log.contains("foutcode van Keycloak: $inDeLog,"), log)
        assertTrue(bronnen.isNotEmpty(), "de canary lokt niets uit en bewijst dus niets")
        // De omschrijving is vrije tekst; alleen de geklemde categorieën citeren hem.
        assertTrue(QUARKUS_OIDC_MET_TOKEN.containsAll(bronnen), "vrije tekst uit een niet-geklemde categorie: $bronnen")
    }

    @Test
    fun `een weigering logt de sub, geen naam of e-mail`() {
        val sessie = ingelogd(listOf("stelsel-admin"))

        val log = Logvanger().use { logvanger ->
            given().cookies(sessie).`when`().get("/api/v1/meldingen").then().statusCode(403)
            given().cookies(sessie).`when`().get("/api/v1/ik").then().statusCode(200)
            logvanger.tekst()
        }

        assertTrue(log.contains("(sub sub-alice)"), log)
        assertTrue(log.contains("niet gelden: [stelsel-admin]"), log)
        assertFalse(log.contains(NAAM) || log.contains(EMAIL), log)
    }

    @Test
    fun `de categorieën van quarkus-oidc die het token citeren, staan uit`() {
        val config = ConfigProvider.getConfig()

        QUARKUS_OIDC_MET_TOKEN.forEach { categorie ->
            listOf("level", "min-level").forEach { sleutel ->
                assertEquals("OFF", config.getValue("quarkus.log.category.\"$categorie\".$sleutel", String::class.java), "$categorie $sleutel")
            }
        }
    }

    @Test
    fun `introspectie staat uit`() {
        assertEquals(false, ConfigProvider.getConfig().getValue("quarkus.oidc.token.allow-jwt-introspection", Boolean::class.java))
    }

    @ParameterizedTest
    @ValueSource(strings = ["nonce", "audience"])
    fun `een ID-token dat niet klopt, wordt geweigerd zonder naam of e-mail in de log`(fout: String) {
        val (status, bronnen) = Logvanger(open = ALLES).use { logvanger ->
            val terug = terugVanKeycloak { nonce ->
                val id = if (fout == "nonce") idToken("andere-nonce") else idToken(nonce, audience = "democonsole")

                tokenAntwoord(id, accessToken(listOf(Testrollen.STELSEL_BEHEERDER)))
            }

            assertTrue(logvanger.tekst().contains("Inloggen mislukt"), "de eigen melding ontbreekt")

            terug.statusCode to logvanger.bronnenVan(listOf(NAAM, EMAIL))
        }

        assertEquals(401, status)
        assertTrue(bronnen.isNotEmpty(), "de canary lokt niets uit en bewijst dus niets")
        assertTrue(QUARKUS_OIDC_MET_TOKEN.containsAll(bronnen), "naam of e-mail uit een niet-geklemde categorie: $bronnen")
    }

    private fun idToken(nonce: String?, audience: String = AlsInProd.CLIENT, geldig: Long = 300): String =
        Jwt.preferredUserName(NAAM).subject("sub-alice").issuer(issuer).audience(audience).claim("email", EMAIL)
            .claim("azp", AlsInProd.CLIENT).expiresIn(geldig)
            .apply { if (nonce != null) claim("nonce", nonce) }
            .jws().keyId("1").sign("privateKey.jwk")

    /** Zoals Keycloak het uitgeeft: `aud=account`, geen nonce, de realm-rollen in `realm_access`. */
    private fun accessToken(rollen: List<String>, geldig: Long = 300): String =
        Jwt.preferredUserName(NAAM).subject("sub-alice").issuer(issuer).audience("account").claim("email", EMAIL)
            .claim("azp", AlsInProd.CLIENT).expiresIn(geldig)
            .claim("realm_access", mapOf("roles" to rollen))
            .jws().keyId("1").sign("privateKey.jwk")

    private companion object {
        const val TOKEN_PAD = "/auth/realms/quarkus/token"
        const val NAAM = "alice-canary"
        const val EMAIL = "alice-canary@voorbeeld.nl"
        /** Kort genoeg om op te wachten, lang genoeg voor een trage eerste login (JWKS ophalen). */
        const val GELDIG_S = 5L
        const val VERLOPEN_MS = GELDIG_S * 1000 + 1_000
    }
}
