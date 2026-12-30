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
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtRepository
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieConfig
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.URL
import java.time.Instant
import java.util.UUID

/** Mislukte aanmeldingen opnieuw aanbieden over HTTP, op de beheerpoort: wat er verandert, en wie het mag. */
@QuarkusTest
@TestProfile(BeheerhandelingenTest.Profiel::class)
class OpnieuwAanbiedenTest {

    @TestHTTPResource(value = "/beheerportaal/v1/aanmeldingen/_heraanbieden", management = true)
    lateinit var adres: URL

    @Inject
    lateinit var opslag: BeheerhandelingOpslag

    @Inject
    lateinit var berichten: BerichtRepository

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    lateinit var config: PublicatieConfig

    private val keycloak get() = BeheerhandelingenTest.Keycloak.server

    @BeforeEach
    fun leeg() = QuarkusTransaction.requiringNew().run {
        listOf("beheerhandelingen", "publicatie_deliveries", "bericht_status", "bijlagen", "berichten").forEach {
            entityManager.createNativeQuery("DELETE FROM $it").executeUpdate()
        }
    }

    private fun aanmelding(doel: String = "aanmeld", status: String = "MISLUKT", verwijderd: Boolean = false): Long {
        val bericht = Bericht(
            berichtId = UUID.randomUUID(),
            afzender = Oin(NagebootsteKeycloak.OIN),
            ontvanger = Bsn("999993653"),
            onderwerp = "onderwerp",
            inhoud = "inhoud",
            tijdstipOntvangst = VROEGER,
            publicatietijdstip = VROEGER,
        )

        return QuarkusTransaction.requiringNew().call {
            berichten.save(bericht)

            if (verwijderd) {
                entityManager.createNativeQuery("UPDATE berichten SET verwijderd_op = now() WHERE bericht_id = ?1")
                    .setParameter(1, bericht.berichtId).executeUpdate()
            }

            val id = entityManager.createNativeQuery(
                """
                INSERT INTO publicatie_deliveries
                  (bericht_db_id, doel, status, pogingen, volgende_poging, laatste_fout, aangemaakt_op, laatste_oorzaak, laatste_http_status)
                VALUES (?1, ?2, ?3, 5, ?4, 'fout', ?4, 'HTTP_FOUT', 503) RETURNING id
                """.trimIndent(),
            )
                .setParameter(1, berichten.findDbIdByBerichtId(bericht.berichtId))
                .setParameter(2, doel).setParameter(3, status).setParameter(4, VROEGER)
                .singleResult

            (id as Number).toLong()
        }
    }

    private data class Rij(val status: String, val pogingen: Int, val volgendePoging: Instant, val fout: List<Any?>)

    private fun rij(id: Long): Rij = QuarkusTransaction.requiringNew().call {
        val velden = entityManager.createNativeQuery(
            "SELECT status, pogingen, volgende_poging, laatste_fout, laatste_oorzaak, laatste_http_status FROM publicatie_deliveries WHERE id = ?1",
        )
            .setParameter(1, id).singleResult as Array<*>

        Rij(velden[0] as String, (velden[1] as Number).toInt(), velden[2] as Instant, velden.drop(3))
    }

    private fun rol(naam: String, oin: String = NagebootsteKeycloak.OIN) = keycloak.token("magazijn-$oin-$naam")

    private fun biedAan(
        body: String = """{"doel": "aanmeld"}""",
        token: String? = rol("beheerder"),
        type: ContentType = ContentType.JSON,
        filter: OpenApiValidationFilter = alleenAntwoord,
    ): ValidatableResponse {
        val verzoek = given().filter(filter).contentType(type).header("Authorization", "Bearer $PORTAAL").body(body)

        token?.let { verzoek.header("X-Beheerder-Token", it) }

        return verzoek.`when`().post(adres).then()
    }

    // --- wat er verandert ----------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3])
    fun `elke mislukte aanmelding voor de bestemming krijgt een volle nieuwe reeks pogingen`(aantal: Int) {
        // Zonder instelling kent het magazijn een bestemming van een eerdere aanmelding.
        aanmelding(status = "GEPUBLICEERD")

        val ids = List(aantal) { aanmelding() }
        val voor = Instant.now().minusSeconds(1)

        biedAan(filter = contract).statusCode(200).header("Cache-Control", equalTo("no-store")).body("aantal", equalTo(aantal))

        ids.map(::rij).forEach {
            assertEquals("TE_PUBLICEREN", it.status)
            assertEquals(0, it.pogingen)
            assertTrue(it.volgendePoging in voor..Instant.now().plusSeconds(1), "volgende poging op ${it.volgendePoging}")
            assertEquals(listOf("fout", "HTTP_FOUT", 503), it.fout)
        }

        val handeling = opslag.lees(0, 10).handelingen.single()

        assertEquals(Handelingsoort.AANMELDINGEN_OPNIEUW_AANGEBODEN, handeling.soort)
        assertEquals(NagebootsteKeycloak.SUB, handeling.beheerder)
        assertEquals("$aantal voor aanmeld", handeling.betreft)
        assertEquals(Handelinguitkomst.GESLAAGD, handeling.uitkomst)
    }

    @Test
    fun `een andere bestemming, een verwijderd bericht en elke andere status blijven zoals ze waren`() {
        val ongemoeid = listOf(
            aanmelding(doel = "notificatie"),
            aanmelding(verwijderd = true),
            aanmelding(status = "TE_PUBLICEREN"),
            aanmelding(status = "GEPUBLICEERD"),
        )
        val vooraf = ongemoeid.map(::rij)
        val mislukt = aanmelding()

        biedAan().statusCode(200).body("aantal", equalTo(1))

        assertEquals("TE_PUBLICEREN", rij(mislukt).status)
        assertEquals(vooraf, ongemoeid.map(::rij))
    }

    @Test
    fun `nog eens hetzelfde verzoek raakt niets meer`() {
        aanmelding()

        biedAan().body("aantal", equalTo(1))
        biedAan().statusCode(200).body("aantal", equalTo(0))
    }

    // De poller neemt wie het eerst aan de beurt was, over alle bestemmingen heen.
    @Test
    fun `een grote groep gaat in porties, zodat nieuwe aanmeldingen niet achter de hele groep aansluiten`() {
        val portie = config.batchGrootte() / 2
        val ids = List(2 * portie + 1) { aanmelding() }

        biedAan().statusCode(200).body("aantal", equalTo(ids.size))

        val beurten = ids.map { rij(it).volgendePoging }
        val eerste = beurten.first()

        assertEquals(List(ids.size) { eerste.plus(config.polling().interval().multipliedBy((it / portie).toLong())) }, beurten)
    }

    // De database weigert pas bij de commit; de code is die van een geweigerde constraint, dus geen onzekere commit.
    @Test
    fun `weigert de database de wijziging, dan is het een 500, blijft alles staan en zegt het spoor mislukt`() {
        val mislukt = aanmelding()

        sql(
            "CREATE FUNCTION proef_weiger() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION USING ERRCODE = ''23514''; END'",
            "CREATE CONSTRAINT TRIGGER proef_weiger AFTER UPDATE ON publicatie_deliveries " +
                "DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION proef_weiger()",
        )

        try {
            biedAan(filter = contract).statusCode(500).body("type", equalTo("urn:fbs:fout:interne-fout")).body("instance", containsString("urn:uuid:"))
        } finally {
            sql("DROP TRIGGER proef_weiger ON publicatie_deliveries", "DROP FUNCTION proef_weiger()")
        }

        val handeling = opslag.lees(0, 10).handelingen.single()

        assertEquals("MISLUKT", rij(mislukt).status)
        assertEquals(Handelinguitkomst.MISLUKT, handeling.uitkomst)
        assertEquals("aanmeld", handeling.betreft)
    }

    private fun sql(vararg opdrachten: String) = QuarkusTransaction.requiringNew().run {
        opdrachten.forEach { entityManager.createNativeQuery(it).executeUpdate() }
    }

    @Test
    fun `een bestemming die niet meer is ingesteld, kan nog wel`() {
        aanmelding(doel = "vervallen")

        biedAan("""{"doel": "vervallen"}""").statusCode(200).body("aantal", equalTo(1))
    }

    @Test
    fun `een ingestelde bestemming zonder aanmeldingen geeft nul`() {
        biedAan("""{"doel": "${config.downstreams().keys.first()}"}""").statusCode(200).body("aantal", equalTo(0))
    }

    // --- wie het mag, en wat er geweigerd wordt --------------------------------------------------------

    @Test
    fun `zonder de rol beheerder bij dit magazijn is het een 403, zonder spoor en zonder gevolg`() {
        val mislukt = aanmelding()
        val tokens = listOf(null, "onzin", rol("meekijker"), rol("logboekinzage"), rol("beheerder", oin = "00000001823288444000"))

        tokens.forEach { biedAan(token = it).statusCode(403).body("type", equalTo("urn:fbs:fout:geen-toegang")) }

        assertEquals("MISLUKT", rij(mislukt).status)
        assertEquals(0, opslag.lees(0, 10).totaal)
    }

    @Test
    fun `wie wel is vastgesteld maar de rol mist, staat in de log, zonder token`() {
        val token = rol("meekijker")
        val log = Logvanger().use {
            biedAan(token = token).statusCode(403)
            it.tekst()
        }

        assertTrue("Beheerder ${NagebootsteKeycloak.SUB} heeft geen van de rollen [BEHEERDER]" in log, log)
        assertFalse(token in log)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "null", "[]", "{}", "geen json 4711", """{"doel": null}""", """{"doel": 4711}""", """{"doel": ""}""", """{"doel": " aanmeld"}""",
            """{"doel": "AANMELD4711"}""", """{"doel": "a' OR '4711'='4711"}""", """{"doel": ["aanmeld"]}""", """{"doel": "x4711"}""",
        ],
    )
    fun `zonder geldige bestemming is het een 400, zonder de invoer te herhalen`(body: String) {
        val mislukt = aanmelding()

        val log = Logvanger().use {
            biedAan(body).statusCode(400).body("type", equalTo("urn:fbs:fout:ongeldig-verzoek")).body(not(containsString("4711")))
            it.tekst()
        }

        assertFalse("4711" in log, log)

        assertEquals("MISLUKT", rij(mislukt).status)
        assertEquals(0, opslag.lees(0, 10).totaal)
    }

    @Test
    fun `iets anders dan JSON is een 415, en een andere methode een 405`() {
        biedAan(type = ContentType.TEXT).statusCode(415).body("type", equalTo("urn:fbs:fout:ongeldig-verzoek"))

        given().header("Authorization", "Bearer $PORTAAL").`when`().get(adres).then().statusCode(405)
            .header("Allow", equalTo("POST")).contentType("application/problem+json")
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
