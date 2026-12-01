package nl.rijksoverheid.moz.fbs.magazijnsimulator.magazijn

import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.endsWith
import org.hamcrest.Matchers.emptyIterable
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import nl.rijksoverheid.moz.fbs.magazijnsimulator.MagazijnTestBasis
import org.junit.jupiter.params.provider.ValueSource

/**
 * Pint het gedrag van de pad-routering vast: welk magazijn er wordt gekozen, wat er gebeurt als er
 * geen te kiezen valt, en — het scherpste punt — dat het magazijn-prefix in de HAL-links terugkomt.
 *
 * Die laatste assertie is de reden dat deze test bestaat. De resources bouwen hun links uit
 * `UriInfo.baseUriBuilder`, en of de herschreven `baseUri` daar doorkomt is een eigenschap van de
 * JAX-RS-implementatie, niet van onze code. Breekt dat bij een Quarkus-upgrade, dan wijzen de links
 * van honderd magazijnen stilzwijgend naar het verkeerde adres; hier valt het om.
 */
@QuarkusTest
class MagazijnPadFilterTest : MagazijnTestBasis() {

    @Test
    fun `berichtenlijst van een bekend magazijn is leeg en spec-vormig`() {
        given()
            .header(ONTVANGER_HEADER, ONTVANGER)
            .`when`().get("/magazijn/$MAGAZIJN_EEN/api/v1/berichten")
            .then()
            .statusCode(200)
            .contentType("application/json")
            .body("berichten", emptyIterable<Any>())
            .body("page", equalTo(0))
            .body("pageSize", equalTo(20))
            .body("totalElements", equalTo(0))
            .body("totalPages", equalTo(0))
    }

    @Test
    fun `de HAL-links dragen de OIN van het aangeroepen magazijn`() {
        given()
            .header(ONTVANGER_HEADER, ONTVANGER)
            .`when`().get("/magazijn/$MAGAZIJN_EEN/api/v1/berichten")
            .then()
            .statusCode(200)
            // Exact en niet "bevat": een link die het prefix draagt maar er iets achter plakt, is
            // net zo kapot als een link zonder prefix, en `containsString` ziet dat verschil niet.
            .body("_links.self.href", endsWith("/magazijn/$MAGAZIJN_EEN/api/v1/berichten?page=0&pageSize=20"))
            .body("_links.first.href", endsWith("/magazijn/$MAGAZIJN_EEN/api/v1/berichten?page=0&pageSize=20"))
            .body("_links.last.href", endsWith("/magazijn/$MAGAZIJN_EEN/api/v1/berichten?page=0&pageSize=20"))
    }

    /**
     * Twee magazijnen naast elkaar, niet één: met één ingeschreven magazijn zou een filter dat
     * altijd het eerste kiest er net zo goed uitzien als een filter dat op de OIN discrimineert.
     */
    @Test
    fun `elk magazijn krijgt zijn eigen links, niet die van zijn buurman`() {
        given()
            .header(ONTVANGER_HEADER, ONTVANGER)
            .`when`().get("/magazijn/$MAGAZIJN_TWEE/api/v1/berichten")
            .then()
            .statusCode(200)
            .body("_links.self.href", containsString("/magazijn/$MAGAZIJN_TWEE/api/v1/berichten"))
            .body("_links.self.href", not(containsString(MAGAZIJN_EEN)))
    }

    @Test
    fun `query-parameters komen terug in de links`() {
        given()
            .header(ONTVANGER_HEADER, ONTVANGER)
            .queryParam("page", 0)
            .queryParam("pageSize", 5)
            .queryParam("afzender", MAGAZIJN_TWEE)
            .`when`().get("/magazijn/$MAGAZIJN_EEN/api/v1/berichten")
            .then()
            .statusCode(200)
            .body("pageSize", equalTo(5))
            .body("_links.self.href", containsString("pageSize=5"))
            .body("_links.self.href", containsString("afzender=$MAGAZIJN_TWEE"))
    }

    @Test
    fun `een onbekende OIN levert 404 met de OIN in het antwoord, geen ander magazijn`() {
        given()
            .header(ONTVANGER_HEADER, ONTVANGER)
            .`when`().get("/magazijn/$ONBEKEND_MAGAZIJN/api/v1/berichten")
            .then()
            .statusCode(404)
            .contentType("application/problem+json")
            .body("status", equalTo(404))
            .body("detail", containsString(ONBEKEND_MAGAZIJN))
    }

    /**
     * Alles wat niet de vorm `/magazijn/<OIN>/api/v1/…` heeft, hoort dezelfde nette 404 te geven —
     * ook een OIN-achtige waarde die het niet is. Zonder de magazijn-root zou het filter moeten
     * gokken wat een eerste padsegment betekent.
     */
    @ParameterizedTest
    @ValueSource(
        strings = [
            "/api/v1/berichten",
            "/berichten",
            "/magazijn",
            "/magazijn/$MAGAZIJN_EEN",
            "/magazijn/$MAGAZIJN_EEN/berichten",
            "/magazijn/$MAGAZIJN_EEN/api/berichten",
            "/magazijn/$MAGAZIJN_EEN/api/v2/berichten",
            "/magazijn/12345/api/v1/berichten",
            "/magazijn/000000090000000000011/api/v1/berichten",
        ],
    )
    fun `een pad zonder bruikbaar magazijn-prefix levert 404 problem+json`(pad: String) {
        given()
            .header(ONTVANGER_HEADER, ONTVANGER)
            .`when`().get(pad)
            .then()
            .statusCode(404)
            .contentType("application/problem+json")
            .body("status", equalTo(404))
    }

    /**
     * Het beheerpad is ook via het magazijn-prefix te bereiken — `/magazijn/<OIN>/api/v1/beheer/…`
     * herschrijft naar `/beheer/…` — en dan zou het gedrag-filter er wél op slaan: een magazijn dat
     * op stuk staat, is langs die route niet meer te repareren. Het filter breekt dat af, en de
     * melding zegt wat er aan de hand is: de vorm van dit pad klopte, alleen de weg niet.
     */
    @ParameterizedTest
    @ValueSource(strings = ["/magazijn/$MAGAZIJN_EEN/api/v1/beheer/magazijnen", "/magazijn/$MAGAZIJN_EEN/api/v1/beheer/seed"])
    fun `het beheerpad is niet via een magazijn te bereiken`(pad: String) {
        given()
            .header(ONTVANGER_HEADER, ONTVANGER)
            .`when`().get(pad)
            .then()
            .statusCode(404)
            .contentType("application/problem+json")
            .body("detail", containsString("/beheer/"))
            .body("detail", not(containsString("hoort de vorm")))
    }

    /**
     * Het tweede padsegment is invoer van de aanroeper en kan van alles zijn — een BSN, of tekst die
     * hij zelf koos. Alleen iets met de vorm van een OIN mag terug het antwoord in; de rest zou via
     * de body en de access-logs een waarde vasthouden die daar niet hoort.
     */
    @Test
    fun `een tweede segment dat geen OIN is komt niet terug in het antwoord`() {
        given()
            .header(ONTVANGER_HEADER, ONTVANGER)
            .`when`().get("/magazijn/999993653/api/v1/berichten")
            .then()
            .statusCode(404)
            .contentType("application/problem+json")
            .body("detail", not(containsString("999993653")))
    }

    /**
     * Accolades zijn geen geldige URI-tekens, maar gecodeerd is `%7Bid%7D` een pad dat elke client
     * kan sturen. Quarkus REST bouwt `UriInfo.requestUri` met een `UriBuilder` die accolades als
     * URI-template leest. Een ongeldig bericht-id mag langs die weg geen 500 worden; het echte
     * magazijn geeft er een 400 op, want `{id}` is geen UUID.
     */
    @Test
    fun `een pad met gecodeerde accolades levert 400 problem+json en geen serverfout`() {
        given()
            .urlEncodingEnabled(false)
            .header(ONTVANGER_HEADER, ONTVANGER)
            .`when`().get("/magazijn/$MAGAZIJN_EEN/api/v1/berichten/%7Bid%7D")
            .then()
            .statusCode(400)
            .contentType("application/problem+json")
    }

    /**
     * Quarkus REST kan van zo'n pad geen URI maken en gooit een 404 met een
     * `IllegalArgumentException` als oorzaak; de melding daarvan citeert het aangeboden pad. De
     * mapper maakt er een 400 van (ongeldige parameter). De log noemt de oorzaak, maar neemt de
     * melding niet over.
     */
    @Test
    fun `een pad dat geen URI oplevert, komt niet in de log`() {
        val log = Logvanger().use { logvanger ->
            given()
                .urlEncodingEnabled(false)
                .header(ONTVANGER_HEADER, ONTVANGER)
                .`when`().get("/magazijn/$MAGAZIJN_EEN/api/v1/berichten/%7B999993653x%7D?afzender=999993653x")
                .then()
                .statusCode(400)

            logvanger.tekst()
        }

        assertTrue(log.contains("oorzaak=java.lang.IllegalArgumentException"), log)
        herkenbareDelen("999993653x").forEach { deel -> assertFalse(log.contains(deel), "'$deel' in de log: $log") }
    }

    private companion object {
        const val ONTVANGER_HEADER = "X-Ontvanger"
        const val ONTVANGER = "KVK:90000001"
        const val MAGAZIJN_EEN = "00000009000000000001"
        const val MAGAZIJN_TWEE = "00000009000000000002"
        const val ONBEKEND_MAGAZIJN = "00000009000000009999"
    }
}
