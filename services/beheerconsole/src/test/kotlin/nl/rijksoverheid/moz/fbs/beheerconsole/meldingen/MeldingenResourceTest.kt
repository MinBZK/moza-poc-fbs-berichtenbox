package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.StelselProfiel
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.URL
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class MeldingenProfiel : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> =
        StelselProfiel().configOverrides + ("beheerconsole.meldingen.token" to MeldingenResourceTest.TOKEN)
}

/**
 * Alertmanager stuurt, het scherm leest. Het register is één bean voor de hele testklasse: elke
 * test gebruikt eigen fingerprints en kijkt alleen naar zijn eigen meldingen.
 */
@QuarkusTest
@TestProfile(MeldingenProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.STELSEL_MEEKIJKER], augmentors = [Rolvertaling::class])
class MeldingenResourceTest {

    private fun id() = UUID.randomUUID().toString().replace("-", "").take(16)

    private fun bericht(status: String, vararg meldingen: String) =
        """{"version":"4","status":"$status","receiver":"beheerconsole","groupKey":"{}:{}","alerts":[${meldingen.joinToString(",")}],"externalURL":"http://test-alertmanager:9093"}"""

    private fun melding(
        fingerprint: String,
        status: String = "firing",
        naam: String = "MagazijnVerdwenen",
        runbook: String = "https://github.com/MinBZK/moza-poc-fbs-berichtenbox/blob/main/docs/operator-handleiding.md#meldingen",
        startsAt: String = "2026-11-30T12:00:00.123456789Z",
        endsAt: String = "0001-01-01T00:00:00Z",
    ) = """{"status":"$status","labels":{"alertname":"$naam","severity":"critical","omgeving":"test","magazijn":"00000001823288444000"},""" +
        """"annotations":{"summary":"Magazijn weg","description":"Kijk of het draait.","runbook_url":"$runbook"},""" +
        """"startsAt":"$startsAt","endsAt":"$endsAt","generatorURL":"http://test-prometheus:9090/graph","fingerprint":"$fingerprint"}"""

    // De webhook op de beheerpoort: <root>/meldingen, dus /q/meldingen.
    @TestHTTPResource(value = "/meldingen", management = true)
    lateinit var webhook: URL

    private fun stuur(body: String, token: String? = TOKEN) =
        given().contentType(ContentType.JSON).body(body)
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .`when`().post(webhook)

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "Bearer", "Bearer fout", "Basic $TOKEN", TOKEN])
    fun `zonder geldig token een 401 als problem`(authorization: String?) {
        given().contentType(ContentType.JSON).body(bericht("firing", melding(id())))
            .apply { if (authorization != null) header("Authorization", authorization) }
            .`when`().post(webhook).then()
            .statusCode(401)
            .contentType("application/problem+json")
            .header("WWW-Authenticate", equalTo("Bearer realm=\"beheerconsole\""))
            .body("type", equalTo("urn:fbs:fout:geen-toegang"))
    }

    // Het token gaat vóór de body: wie geen token heeft, krijgt geen uitspraak over het bericht.
    @Test
    fun `zonder token ook bij een ongeldig bericht een 401`() {
        stuur("geen json", token = null).then().statusCode(401)
        stuur("""{"version":"4","status":"brandt"}""", token = "fout").then().statusCode(401)
    }

    @Test
    fun `de hartslag staat in de lijst als tijdstip, niet als melding`() {
        val id = id()

        stuur(bericht("firing", melding(id, naam = "Watchdog"))).then().statusCode(204)

        given().`when`().get("/api/v1/meldingen").then()
            .body("laatsteHartslag", notNullValue())
            .body("meldingen.findAll { it.id == '$id' }", hasSize<Any>(0))
    }

    @Test
    fun `een body die geen json is geeft een 415`() {
        given().contentType("text/plain").header("Authorization", "Bearer $TOKEN").body("tekst")
            .`when`().post(webhook).then().statusCode(415).contentType("application/problem+json")
    }

    // De publieke API kent geen POST meer: Alertmanager gaat via de beheerpoort.
    @Test
    fun `op de publieke API kan niemand meldingen plaatsen`() {
        given().contentType(ContentType.JSON).header("Authorization", "Bearer $TOKEN").body(bericht("firing", melding(id())))
            .`when`().post("/api/v1/meldingen").then().statusCode(405)
    }

    @Test
    fun `de lijst zegt vanaf wanneer hij volledig is`() {
        given().`when`().get("/api/v1/meldingen").then().statusCode(200).body("volledigVanaf", notNullValue())
    }

    // Hiertegen zet het scherm de hartslag af, dus het moet de tijd van dit antwoord zijn.
    @Test
    fun `de lijst zegt wanneer hij is opgesteld`() {
        val voor = Instant.now()

        val opgesteldOp = Instant.parse(given().`when`().get("/api/v1/meldingen").then().statusCode(200).extract().path("opgesteldOp"))

        assertFalse(opgesteldOp.isBefore(voor))
        assertFalse(opgesteldOp.isAfter(Instant.now()))
    }

    @Test
    fun `een geweigerde melding komt niet in de lijst`() {
        val id = id()

        stuur(bericht("firing", melding(id)), token = "fout").then().statusCode(401)

        given().`when`().get("/api/v1/meldingen").then().statusCode(200)
            .body("meldingen.findAll { it.id == '$id' }", hasSize<Any>(0))
    }

    @Test
    fun `een lopende melding verschijnt in de lijst`() {
        val id = id()

        stuur(bericht("firing", melding(id))).then().statusCode(204)

        given().`when`().get("/api/v1/meldingen").then().statusCode(200)
            .body("_links.self.href", equalTo("/api/v1/meldingen"))
            .body("meldingen.find { it.id == '$id' }.naam", equalTo("MagazijnVerdwenen"))
            .body("meldingen.find { it.id == '$id' }.status", equalTo("ACTIEF"))
            .body("meldingen.find { it.id == '$id' }.ernst", equalTo("critical"))
            .body("meldingen.find { it.id == '$id' }.samenvatting", equalTo("Magazijn weg"))
            .body("meldingen.find { it.id == '$id' }.labels.magazijn", equalTo("00000001823288444000"))
            .body("meldingen.find { it.id == '$id' }.labels.alertname", nullValue())
            .body("meldingen.find { it.id == '$id' }.opgelostOp", nullValue())
    }

    @Test
    fun `herstel maakt een melding opgelost`() {
        val id = id()
        // Een tijdstip van nu: een opgeloste melding van meer dan een dag oud ruimt het register zelf op.
        val einde = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()

        stuur(bericht("firing", melding(id))).then().statusCode(204)
        stuur(bericht("resolved", melding(id, status = "resolved", endsAt = einde))).then().statusCode(204)

        given().`when`().get("/api/v1/meldingen").then()
            .body("meldingen.find { it.id == '$id' }.status", equalTo("OPGELOST"))
            .body("meldingen.find { it.id == '$id' }.opgelostOp", equalTo(einde))
    }

    // Zoals een handmatig verzoek dat alleen de status omzet: de lege eindtijd van een lopende melding.
    @Test
    fun `herstel met de lege eindtijd van Alertmanager blijft zichtbaar als opgelost`() {
        val id = id()

        stuur(bericht("firing", melding(id))).then().statusCode(204)
        stuur(bericht("resolved", melding(id, status = "resolved"))).then().statusCode(204)

        given().`when`().get("/api/v1/meldingen").then()
            .body("meldingen.find { it.id == '$id' }.status", equalTo("OPGELOST"))
            .body("meldingen.find { it.id == '$id' }.opgelostOp", notNullValue())
    }

    @Test
    fun `een bericht met meerdere meldingen verwerkt ze allemaal`() {
        val ids = List(3) { id() }

        stuur(bericht("firing", *ids.map { melding(it) }.toTypedArray())).then().statusCode(204)

        given().`when`().get("/api/v1/meldingen").then()
            .body("meldingen.findAll { it.id in ['${ids.joinToString("','")}'] }", hasSize<Any>(3))
    }

    @Test
    fun `een handleiding die geen https-adres is valt weg`() {
        val id = id()

        stuur(bericht("firing", melding(id, runbook = "javascript:alert(1)"))).then().statusCode(204)

        given().`when`().get("/api/v1/meldingen").then()
            .body("meldingen.find { it.id == '$id' }.handleiding", nullValue())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"version":"4","status":"firing"}""",
            """{"version":"4","status":"brandt","alerts":[]}""",
            """{"version":"4","status":"firing","alerts":[{"status":"firing","labels":{},"startsAt":"2026-11-30T12:00:00Z"}]}""",
            """{"version":"4","status":"firing","alerts":[{"status":"firing","labels":{},"startsAt":"2026-11-30T12:00:00Z","fingerprint":"GEEN-HEX"}]}""",
            """{"version":"4","status":"firing","alerts":[{"status":"firing","labels":{},"startsAt":"gisteren","fingerprint":"ab"}]}""",
            "geen json",
            """{"version":"4","status":"firing","alerts":[null]}""",
            """{"version":"4","status":"firing","alerts":[{"status":"firing","labels":{"geen naam":"x"},"startsAt":"2026-11-30T12:00:00Z","fingerprint":"ab"}]}""",
            """{"version":"4","status":"firing","alerts":[{"status":"firing","labels":{},"annotations":{"9cijfer":"x"},"startsAt":"2026-11-30T12:00:00Z","fingerprint":"ab"}]}""",
        ],
    )
    fun `een bericht buiten het schema geeft een 400`(body: String) {
        stuur(body).then().statusCode(400).contentType("application/problem+json")
    }

    // Een labelnaam van 100 tekens is de grens; een langere houdt een melding bij het geheugen.
    @Test
    fun `een labelnaam boven de grens geeft een 400, op de grens niet`() {
        val melding = { naam: String ->
            """{"status":"firing","labels":{"$naam":"x"},"startsAt":"2026-11-30T12:00:00Z","fingerprint":"${id()}"}"""
        }

        stuur(bericht("firing", melding("a".repeat(100)))).then().statusCode(204)
        stuur(bericht("firing", melding("a".repeat(101)))).then().statusCode(400)
    }

    // Boven het maximum blijft de lijst op het maximum. Eén bericht mag niet meer meldingen hebben dan
    // het register houdt, dus twee berichten.
    @Test
    fun `de lijst blijft begrensd`() {
        stuur(bericht("firing", *List(Meldingenregister.MAXIMUM) { melding(id()) }.toTypedArray())).then().statusCode(204)
        stuur(bericht("firing", melding(id()))).then().statusCode(204)

        given().`when`().get("/api/v1/meldingen").then()
            .body("meldingen", hasSize<Any>(Meldingenregister.MAXIMUM))
    }

    @Test
    fun `een bericht met meer meldingen dan het register houdt, geeft een 400`() {
        stuur(bericht("firing", *List(Meldingenregister.MAXIMUM + 1) { melding(id()) }.toTypedArray())).then().statusCode(400)
    }

    companion object {
        const val TOKEN = "test-meldingen-9b2e"
    }
}
