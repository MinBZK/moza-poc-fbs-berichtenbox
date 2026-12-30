package nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import io.mockk.every
import io.mockk.mockk
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.runtime.Startup
import io.quarkus.scheduler.Scheduled
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.URL
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Het spoor van beheerhandelingen: vastleggen, bewaren en inzien, tegen de echte database en over HTTP. */
@QuarkusTest
@TestProfile(BeheerhandelingenTest.Profiel::class)
class BeheerhandelingenTest {

    @TestHTTPResource(value = "/beheerportaal/v1/handelingen", management = true)
    lateinit var adres: URL

    @Inject
    lateinit var handelingen: Beheerhandelingen

    @Inject
    lateinit var opslag: BeheerhandelingOpslag

    @Inject
    lateinit var entityManager: EntityManager

    private val keycloak get() = Keycloak.server

    private val alice = Beheerder(NagebootsteKeycloak.SUB, setOf(Beheerrol.BEHEERDER))

    @BeforeEach
    fun leeg() = QuarkusTransaction.requiringNew().run { entityManager.createNativeQuery("DELETE FROM beheerhandelingen").executeUpdate() }

    private fun rij(begonnenOp: Instant, betreft: String) = QuarkusTransaction.requiringNew().run {
        entityManager.createNativeQuery(
            "INSERT INTO beheerhandelingen (begonnen_op, beheerder, handeling, betreft, uitkomst) VALUES (?1, 'iemand', 'BERICHT_AANGELEVERD', ?2, 'GESLAAGD')",
        ).setParameter(1, begonnenOp).setParameter(2, betreft).executeUpdate()
    }

    private fun lees(rol: String? = "beheerder", vararg parameters: Pair<String, Any>): ValidatableResponse {
        val rollen = listOfNotNull(rol?.let { "magazijn-${NagebootsteKeycloak.OIN}-$it" }).toTypedArray()

        return leesMet(keycloak.token(*rollen), *parameters)
    }

    private fun leesMet(token: String, vararg parameters: Pair<String, Any>): ValidatableResponse =
        given().filter(contract).header("Authorization", "Bearer $PORTAAL").header("X-Beheerder-Token", token)
            .queryParams(parameters.toMap()).`when`().get(adres).then()

    // --- vastleggen ----------------------------------------------------------------------------------

    @Test
    fun `een geslaagde handeling staat er met wie, wat en wanneer`() {
        val voor = Instant.now()
        val resultaat = handelingen.voerUit(alice, Handelingsoort.BERICHT_AANGELEVERD, { "bericht-$it" }) { 7 }
        val vastgelegd = opslag.lees(0, 10).handelingen.single()

        assertEquals(7, resultaat)
        assertEquals(alice.sub, vastgelegd.beheerder)
        assertEquals(Handelingsoort.BERICHT_AANGELEVERD, vastgelegd.soort)
        assertEquals("bericht-7", vastgelegd.betreft)
        assertEquals(Handelinguitkomst.GESLAAGD, vastgelegd.uitkomst)
        assertTrue(vastgelegd.begonnenOp in voor.minusSeconds(1)..Instant.now().plusSeconds(1))
    }

    @Test
    fun `een mislukte handeling staat er ook, en de fout gaat door`() {
        val fout = assertThrows<IllegalStateException> {
            handelingen.voerUit<Unit>(alice, Handelingsoort.BERICHT_AANGELEVERD, { "nooit" }) { error("mislukt") }
        }
        val vastgelegd = opslag.lees(0, 10).handelingen.single()

        assertEquals("mislukt", fout.message)
        assertEquals(Handelinguitkomst.MISLUKT, vastgelegd.uitkomst)
        assertNull(vastgelegd.betreft)
    }

    @Test
    fun `ook na een Error staat de handeling als mislukt in het spoor`() {
        assertThrows<OutOfMemoryError> {
            handelingen.voerUit<Unit>(alice, Handelingsoort.BERICHT_AANGELEVERD, { null }) { throw OutOfMemoryError("nagebootst") }
        }

        assertEquals(Handelinguitkomst.MISLUKT, opslag.lees(0, 10).handelingen.single().uitkomst)
    }

    // De handeling draait zijn eigen transactie terug; het spoor hoort dan te blijven staan.
    @Test
    fun `het spoor overleeft een transactie die wordt teruggedraaid`() {
        assertThrows<IllegalStateException> {
            QuarkusTransaction.requiringNew().run {
                handelingen.voerUit<Unit>(alice, Handelingsoort.BERICHT_AANGELEVERD, { null }) { error("terug") }
            }
        }

        assertEquals(Handelinguitkomst.MISLUKT, opslag.lees(0, 10).handelingen.single().uitkomst)
    }

    @Test
    fun `tijdens de handeling staat hij al vast`() {
        handelingen.voerUit(alice, Handelingsoort.BERICHT_AANGELEVERD, { null }) {
            assertEquals(Handelinguitkomst.BEGONNEN, opslag.lees(0, 10).handelingen.single().uitkomst)
        }
    }

    @Test
    fun `lukt het vastleggen niet, dan gaat de handeling niet door`() {
        val kapot = mockk<BeheerhandelingOpslag>()
        every { kapot.begin(any(), any(), any()) } throws IllegalStateException("geen database")
        var gedaan = false

        assertThrows<IllegalStateException> {
            Beheerhandelingen(kapot).voerUit(alice, Handelingsoort.BERICHT_AANGELEVERD, { null }) { gedaan = true }
        }

        assertEquals(false, gedaan)
    }

    @Test
    fun `lukt alleen het afronden niet, dan telt de handeling, met een melding in de log`() {
        val kapot = mockk<BeheerhandelingOpslag>()
        every { kapot.begin(any(), any(), any()) } returns 12
        every { kapot.rondAf(any(), any(), any()) } throws IllegalStateException("geen database")

        val log = Logvanger().use { logvanger ->
            assertEquals("klaar", Beheerhandelingen(kapot).voerUit(alice, Handelingsoort.BERICHT_AANGELEVERD, { it }) { "klaar" })
            logvanger.tekst()
        }

        assertTrue("BEHEERHANDELING_NIET_AFGEROND: handeling 12 (BERICHT_AANGELEVERD) is GESLAAGD" in log, log)
    }

    @Test
    fun `wat vooraf bekend is, blijft staan als de handeling mislukt, en maakt anders plaats voor het resultaat`() {
        assertThrows<IllegalStateException> {
            handelingen.voerUit<String>(alice, Handelingsoort.AANMELDINGEN_OPNIEUW_AANGEBODEN, { it }, vooraf = "aanmeld") { error("mislukt") }
        }
        handelingen.voerUit(alice, Handelingsoort.AANMELDINGEN_OPNIEUW_AANGEBODEN, { it }, vooraf = "aanmeld") { "3 voor aanmeld" }

        assertEquals(
            setOf(Handelinguitkomst.MISLUKT to "aanmeld", Handelinguitkomst.GESLAAGD to "3 voor aanmeld"),
            opslag.lees(0, 10).handelingen.map { it.uitkomst to it.betreft }.toSet(),
        )
    }

    // --- bewaren -------------------------------------------------------------------------------------

    @Test
    fun `na een jaar verdwijnt een handeling, en geen dag eerder`() {
        val nu = Instant.parse("2027-12-24T03:30:00Z")

        rij(Instant.parse("2026-12-24T03:29:59Z"), "weg")
        rij(Instant.parse("2026-12-24T03:30:00Z"), "blijft")
        rij(nu, "nieuw")

        BeheerhandelingOpschoner(opslag, Clock.fixed(nu, ZoneOffset.UTC), "P1Y").ruimOp()

        assertEquals(listOf("nieuw", "blijft"), opslag.lees(0, 10).handelingen.map { it.betreft })
    }

    @ParameterizedTest
    @ValueSource(strings = ["P0D", "-P1Y", "1Y", "een jaar"])
    fun `een ongeldige bewaartermijn wordt geweigerd, met de naam van de instelling`(termijn: String) {
        val fout = assertThrows<IllegalArgumentException> { BeheerhandelingOpschoner(opslag, Clock.systemUTC(), termijn) }

        assertTrue("retentie.beheerhandelingen.bewaartermijn" in fout.message.orEmpty(), fout.message)
    }

    // Zonder `@Startup` valt een ongeldige termijn pas op bij de eerste nachtelijke ronde. De termijn van de werklijst
    // is standaard gelijk, dus een verwisselde instelling valt alleen hier op.
    @Test
    fun `de opschoner ontstaat bij de start, leest zijn eigen instelling en is gepland`() {
        val klasse = BeheerhandelingOpschoner::class.java
        val instellingen = klasse.constructors.flatMap { it.parameters.toList() }.mapNotNull { it.getAnnotation(ConfigProperty::class.java)?.name }
        val planning = klasse.getDeclaredMethod("ruimOp").getAnnotation(Scheduled::class.java)

        assertTrue(klasse.isAnnotationPresent(Startup::class.java))
        assertEquals(setOf("retentie.beheerhandelingen.bewaartermijn"), instellingen.toSet())
        assertEquals("{retentie.beheerhandelingen.cron}", planning.cron)
        assertEquals(Scheduled.ConcurrentExecution.SKIP, planning.concurrentExecution)
    }

    @Test
    fun `een ronde zonder werk is ook in de log te zien`() {
        val log = Logvanger().use {
            BeheerhandelingOpschoner(opslag, Clock.systemUTC(), "P1Y").ruimOp()
            it.tekst()
        }

        assertTrue("0 beheerhandelingen verwijderd" in log, log)
    }

    @Test
    fun `de ingestelde bewaartermijn is een jaar`() {
        val ingesteld = org.eclipse.microprofile.config.ConfigProvider.getConfig()
            .getValue("retentie.beheerhandelingen.bewaartermijn", String::class.java)

        assertEquals("P1Y", ingesteld)
    }

    // --- inzien --------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = ["beheerder", "logboekinzage"])
    fun `wie meer mag dan meekijken, ziet het spoor`(rol: String) {
        handelingen.voerUit(alice, Handelingsoort.BERICHT_AANGELEVERD, { "bericht" }) { }

        lees(rol).statusCode(200)
            .body("handelingen", hasSize<Any>(1))
            .body("handelingen[0].beheerder", equalTo(alice.sub))
            .body("handelingen[0].soort", equalTo("BERICHT_AANGELEVERD"))
            .body("handelingen[0].betreft", equalTo("bericht"))
            .body("handelingen[0].uitkomst", equalTo("GESLAAGD"))
    }

    @ParameterizedTest
    @EnumSource(Handelingsoort::class)
    fun `elke soort handeling is te lezen volgens de spec`(soort: Handelingsoort) {
        handelingen.voerUit(alice, soort, { null }) { }

        lees().statusCode(200).body("handelingen.soort", equalTo(listOf(soort.name)))
    }

    @Test
    fun `een meekijker, iemand zonder rol en een rol bij een ander magazijn zien niets`() {
        rij(Instant.now(), "geheim")

        val antwoorden = listOf(lees("meekijker"), lees(null), leesMet(keycloak.token("magazijn-00000001823288444000-beheerder")), leesMet("onzin"))

        for (antwoord in antwoorden) {
            antwoord.statusCode(403)
                .contentType("application/problem+json")
                .body("type", equalTo("urn:fbs:fout:geen-toegang"))
                .body(not(containsString("geheim")))
        }
    }

    @Test
    fun `zonder het token van de beheerder is het een 403, zonder dat van het portaal een 401`() {
        given().filter(alleenAntwoord).header("Authorization", "Bearer $PORTAAL").`when`().get(adres).then().statusCode(403)
        given().filter(alleenAntwoord).header("X-Beheerder-Token", keycloak.token()).`when`().get(adres).then().statusCode(401)
    }

    @Test
    fun `de nieuwste staat eerst, per pagina`() {
        val nu = Instant.now().truncatedTo(ChronoUnit.MILLIS)

        for (i in listOf(2, 0, 1)) rij(nu.minusSeconds(i * 60L), "h$i")

        lees("beheerder", "pageSize" to 2).statusCode(200)
            .body("handelingen.betreft", equalTo(listOf("h0", "h1")))
            .body("totalElements", equalTo(3)).body("totalPages", equalTo(2))
        lees("beheerder", "page" to 1, "pageSize" to 2).statusCode(200)
            .body("handelingen.betreft", equalTo(listOf("h2")))
            .body("page", equalTo(1))
    }

    @Test
    fun `zonder handelingen is de lijst leeg`() {
        lees().statusCode(200).body("handelingen", hasSize<Any>(0)).body("totalPages", equalTo(0)).body("pageSize", equalTo(20))
    }

    @ParameterizedTest
    @ValueSource(strings = ["page=-1", "page=x", "pageSize=0", "pageSize=101", "page=1&page=2"])
    fun `ongeldige paginering is een 400`(query: String) {
        given().filter(alleenAntwoord).header("Authorization", "Bearer $PORTAAL")
            .header("X-Beheerder-Token", keycloak.token("magazijn-${NagebootsteKeycloak.OIN}-beheerder"))
            .`when`().get("$adres?$query").then().statusCode(400).body("type", equalTo("urn:fbs:fout:ongeldig-verzoek"))
    }

    // Een half vastgelegde handeling heeft geen onderwerp: het veld ontbreekt, en is niet null.
    @Test
    fun `een handeling die niet is afgerond, is als zodanig te zien`() {
        opslag.begin(alice, Handelingsoort.BERICHT_AANGELEVERD, null)

        lees().statusCode(200)
            .body("handelingen[0].uitkomst", equalTo("BEGONNEN"))
            .body("handelingen[0].containsKey('betreft')", equalTo(false))
    }

    class Keycloak : QuarkusTestResourceLifecycleManager {
        override fun start() = mapOf("fbs.beheerportaal.oidc.issuer" to server.issuer, "fbs.beheerportaal.oidc.client-id" to NagebootsteKeycloak.CLIENT)

        override fun stop() = server.close()

        companion object {
            val server = NagebootsteKeycloak()
        }
    }

    class Profiel : QuarkusTestProfile {
        override fun getConfigOverrides(): Map<String, String> = mapOf(
            "quarkus.scheduler.enabled" to "false",
            "fbs.beheerportaal.token" to PORTAAL,
            "magazijn.publicatie.organisatie.oin" to NagebootsteKeycloak.OIN,
        )

        override fun testResources() = listOf(QuarkusTestProfile.TestResourceEntry(Keycloak::class.java))
    }

    private companion object {
        const val PORTAAL = "test-portaal-token"

        const val SPEC = "beheerportaal/berichtenmagazijn-beheerportaal-api.yaml"

        const val BASIS = "/q/beheerportaal/v1"

        val contract = OpenApiValidationFilter(OpenApiInteractionValidator.createFor(SPEC).withBasePathOverride(BASIS).build())

        /** Voor verzoeken die met opzet ongeldig zijn: alleen het antwoord hoeft te kloppen. */
        val alleenAntwoord = OpenApiValidationFilter(
            OpenApiInteractionValidator.createFor(SPEC).withBasePathOverride(BASIS)
                .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
                .build(),
        )
    }
}
