package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.ValidatableResponse
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.BeheerhandelingOpslag
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.BeheerhandelingenTest
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Handelinguitkomst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Handelingsoort
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.NagebootsteKeycloak
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Afwijkingstatus
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekMeting.Waarschuwing
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekafwijking
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekafwijkingOpslag
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.URL
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Een geval van de werklijst afhandelen over HTTP, op de beheerpoort: wat er verandert, en wie het mag. */
@QuarkusTest
@TestProfile(BeheerhandelingenTest.Profiel::class)
class LogboekafwijkingAfhandelenTest {

    @TestHTTPResource(value = "/beheerportaal/v1/logboekafwijkingen", management = true)
    lateinit var adres: URL

    @Inject
    lateinit var opslag: LogboekafwijkingOpslag

    @Inject
    lateinit var spoor: BeheerhandelingOpslag

    @Inject
    lateinit var entityManager: EntityManager

    @BeforeEach
    fun leeg() = sql("DELETE FROM beheerhandelingen", "DELETE FROM logboekafwijkingen")

    private fun sql(vararg opdrachten: String) = QuarkusTransaction.requiringNew().run {
        opdrachten.forEach { entityManager.createNativeQuery(it).executeUpdate() }
    }

    private fun geval(betreft: String): Long {
        opslag.bewaar(Logboekafwijking(VROEGER, Waarschuwing.OPSLAG_ONZEKER, betreft))

        return opslag.lees(Afwijkingstatus.OPEN, 0, 100).afwijkingen.single { it.afwijking.betreft == betreft }.id
    }

    private fun ids(status: Afwijkingstatus) = opslag.lees(status, 0, 100).afwijkingen.map { it.id }

    private fun rol(naam: String, oin: String = NagebootsteKeycloak.OIN) = BeheerhandelingenTest.Keycloak.server.token("magazijn-$oin-$naam")

    private fun handelAf(
        body: String,
        token: String? = rol("beheerder"),
        type: ContentType = ContentType.JSON,
        filter: OpenApiValidationFilter = alleenAntwoord,
    ): ValidatableResponse {
        val verzoek = given().filter(filter).contentType(type).header("Authorization", "Bearer $PORTAAL").body(body)

        token?.let { verzoek.header("X-Beheerder-Token", it) }

        return verzoek.`when`().post("$adres/_afhandelen").then()
    }

    private fun lees(status: String) =
        given().filter(contract).header("Authorization", "Bearer $PORTAAL").queryParam("status", status).`when`().get(adres).then().statusCode(200)

    @Test
    fun `alleen het gekozen geval gaat van open naar afgehandeld, en het spoor zegt wie dat deed`() {
        val (a, b, c) = listOf("a", "b", "c").map(::geval)
        val voor = Instant.now().minusSeconds(1)

        handelAf("""{"id": $b}""", filter = contract).statusCode(200).body("wasAlAfgehandeld", equalTo(false))

        lees("OPEN").body("afwijkingen.id", equalTo(listOf(c, a).map(Long::toInt))).body("totalElements", equalTo(2))
            .body(not(containsString("afgehandeldOp")))

        val tijdstip = lees("AFGEHANDELD").body("afwijkingen.id", equalTo(listOf(b.toInt()))).body("totalElements", equalTo(1))
            .extract().path<String>("afwijkingen[0].afgehandeldOp")

        assertTrue(Instant.parse(tijdstip) in voor..Instant.now().plusSeconds(1), tijdstip)

        val handeling = spoor.lees(0, 10).handelingen.single()

        assertEquals(Handelingsoort.LOGBOEKAFWIJKING_AFGEHANDELD, handeling.soort)
        assertEquals(NagebootsteKeycloak.SUB, handeling.beheerder)
        assertEquals("geval $b: b", handeling.betreft)
        assertEquals(Handelinguitkomst.GESLAAGD, handeling.uitkomst)
    }

    @Test
    fun `nog eens afhandelen laat het eerste tijdstip staan, en het spoor zegt dat het al gebeurd was`() {
        val id = geval("a")

        handelAf("""{"id": $id}""")

        val eerste = opslag.vind(id)

        handelAf("""{"id": $id}""").statusCode(200).body("wasAlAfgehandeld", equalTo(true))

        assertEquals(eerste, opslag.vind(id))
        assertEquals(listOf("was al afgehandeld, geval $id: a", "geval $id: a"), spoor.lees(0, 10).handelingen.map { it.betreft })
    }

    @Test
    fun `wat het laatst is afgehandeld, staat bij de afgehandelde gevallen bovenaan`() {
        val (a, b) = listOf("a", "b").map(::geval)

        listOf(b, a).forEach { handelAf("""{"id": $it}""") }

        assertEquals(listOf(a, b), ids(Afwijkingstatus.AFGEHANDELD))
    }

    @Test
    fun `een lange omschrijving past in het spoor`() {
        val id = geval("x".repeat(500))

        repeat(2) { handelAf("""{"id": $id}""").statusCode(200) }

        assertEquals(listOf(255, 255), spoor.lees(0, 10).handelingen.map { it.betreft?.length })
    }

    @Test
    fun `van gelijktijdige verzoeken handelt er precies een het geval af`() {
        val id = geval("a")
        val threads = Executors.newFixedThreadPool(4)

        val uitkomsten = try {
            threads.invokeAll(List(4) { Callable { handelAf("""{"id": $id}""").statusCode(200).extract().path<Boolean>("wasAlAfgehandeld") } }).map { it.get() }
        } finally {
            threads.shutdown()
        }

        assertEquals(1, uitkomsten.count { !it }, uitkomsten.toString())
    }

    @Test
    fun `een nummer dat alleen na afronden of omzetten bestaat, is een 400`() {
        val id = geval("a")

        listOf("$id.5", "\"$id\"", "$id.0").forEach { handelAf("""{"id": $it}""").statusCode(400) }

        assertEquals(listOf(id), ids(Afwijkingstatus.OPEN))
    }

    // De database weigert pas bij de commit; de code is die van een geweigerde constraint, dus geen onzekere commit.
    @Test
    fun `weigert de database de wijziging, dan is het een 500, blijft het geval open en zegt het spoor mislukt`() {
        val id = geval("a")

        sql(
            "CREATE FUNCTION proef_weiger() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION USING ERRCODE = ''23514''; END'",
            "CREATE CONSTRAINT TRIGGER proef_weiger AFTER UPDATE ON logboekafwijkingen " +
                "DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION proef_weiger()",
        )

        try {
            handelAf("""{"id": $id}""", filter = contract).statusCode(500).body("type", equalTo("urn:fbs:fout:interne-fout"))
        } finally {
            sql("DROP TRIGGER proef_weiger ON logboekafwijkingen", "DROP FUNCTION proef_weiger()")
        }

        val handeling = spoor.lees(0, 10).handelingen.single()

        assertEquals(listOf(id), ids(Afwijkingstatus.OPEN))
        assertEquals(Handelinguitkomst.MISLUKT, handeling.uitkomst)
        assertEquals("geval $id: a", handeling.betreft)
    }

    @Test
    fun `zonder de rol beheerder bij dit magazijn is het een 403, zonder spoor en zonder gevolg`() {
        val id = geval("a")
        val tokens = listOf(null, "onzin", rol("meekijker"), rol("logboekinzage"), rol("beheerder", oin = "00000001823288444000"))

        tokens.forEach { handelAf("""{"id": $id}""", token = it).statusCode(403).body("type", equalTo("urn:fbs:fout:geen-toegang")) }

        assertEquals(listOf(id), ids(Afwijkingstatus.OPEN))
        assertEquals(0, spoor.lees(0, 10).totaal)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "null", "[]", "{}", "geen json 4711", """{"id": null}""", """{"id": "4711"}""", """{"id": 4711.5}""", """{"id": 0}""", """{"id": -4711}""",
            """{"id": 9223372036854775807}""", """{"id": 99999999999999999994711}""", """{"id": [1]}""",
        ],
    )
    fun `zonder nummer van een bestaand geval is het een 400, zonder spoor en zonder de invoer te herhalen`(body: String) {
        val id = geval("a")

        handelAf(body).statusCode(400).body("type", equalTo("urn:fbs:fout:ongeldig-verzoek")).body(not(containsString("4711")))

        assertEquals(listOf(id), ids(Afwijkingstatus.OPEN))
        assertEquals(0, spoor.lees(0, 10).totaal)
    }

    @Test
    fun `iets anders dan JSON is een 415, en een andere methode een 405`() {
        handelAf("""{"id": 1}""", type = ContentType.TEXT).statusCode(415)

        given().header("Authorization", "Bearer $PORTAAL").`when`().get("$adres/_afhandelen").then().statusCode(405).header("Allow", equalTo("POST"))
    }

    private companion object {
        val VROEGER: Instant = Instant.parse("2026-01-02T03:04:05Z")

        const val PORTAAL = "test-portaal-token"

        const val SPEC = "beheerportaal/berichtenmagazijn-beheerportaal-api.yaml"

        val contract = OpenApiValidationFilter(OpenApiInteractionValidator.createFor(SPEC).withBasePathOverride("/q/beheerportaal/v1").build())

        /** Voor een verzoek dat zelf buiten het contract valt; het antwoord hoort er wel aan te voldoen. */
        val alleenAntwoord = OpenApiValidationFilter(
            OpenApiInteractionValidator.createFor(SPEC).withBasePathOverride("/q/beheerportaal/v1")
                .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
                .build(),
        )
    }
}
