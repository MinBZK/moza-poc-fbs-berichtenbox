package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.report.LevelResolver
import com.atlassian.oai.validator.report.ValidationReport
import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import io.mockk.every
import io.mockk.mockk
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusMock
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekMeting
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekafwijking
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekafwijkingOpslag
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtRepository
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.Mislukoorzaak
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieAchterstand
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieDeliveryRepository
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** De beheerportaal-API over HTTP: wie erbij mag, wat hij toont, en dat hij zich aan zijn spec houdt. */
@QuarkusTest
@TestProfile(BeheerportaalApiTest.MetTokens::class)
class BeheerportaalApiTest {

    @TestHTTPResource(value = "/beheerportaal/v1/aanmeldingen", management = true)
    lateinit var aanmeldingen: URL

    @TestHTTPResource(value = "/beheerportaal/v1/openapi.json", management = true)
    lateinit var spec: URL

    @TestHTTPResource(value = "/beheerportaal/v1/logboekafwijkingen", management = true)
    lateinit var logboekafwijkingen: URL

    @Inject
    lateinit var werklijst: LogboekafwijkingOpslag

    @TestHTTPResource(value = "/beheerportaal/v1/instellingen", management = true)
    lateinit var instellingen: URL

    @Inject
    lateinit var berichten: BerichtRepository

    @Inject
    lateinit var deliveries: PublicatieDeliveryRepository

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    lateinit var achterstand: PublicatieAchterstand

    private val nu: Instant = Instant.now().truncatedTo(ChronoUnit.MILLIS)

    @BeforeEach
    fun leeg() = QuarkusTransaction.requiringNew().run {
        deliveries.deleteAll()
        berichten.deleteAll()
        entityManager.createNativeQuery("DELETE FROM logboekafwijkingen").executeUpdate()
    }

    private fun bericht(publicatietijdstip: Instant = nu.minusSeconds(7_200)): Long {
        val bericht = Bericht(
            berichtId = UUID.randomUUID(),
            afzender = Oin("00000001003214345000"),
            ontvanger = Bsn(BSN),
            onderwerp = ONDERWERP,
            inhoud = "inhoud",
            tijdstipOntvangst = nu.minusSeconds(7_200),
            publicatietijdstip = publicatietijdstip,
        )

        return QuarkusTransaction.requiringNew().call {
            berichten.save(bericht)
            checkNotNull(berichten.findDbIdByBerichtId(bericht.berichtId))
        }
    }

    private fun aanmelding(
        bericht: Long = bericht(),
        doel: String = "notificatie",
        status: String = "TE_PUBLICEREN",
        aangemaaktOp: Instant = nu.minusSeconds(60),
        pogingen: Int = 0,
        oorzaak: Mislukoorzaak? = null,
        httpStatus: Int? = null,
        volgendePoging: Instant = aangemaaktOp,
    ) = QuarkusTransaction.requiringNew().run {
        entityManager.createNativeQuery(
            """
            INSERT INTO publicatie_deliveries
              (bericht_db_id, doel, status, pogingen, volgende_poging, laatste_fout, aangemaakt_op, laatste_oorzaak, laatste_http_status)
            VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS VARCHAR), CAST(? AS INT))
            """.trimIndent(),
        )
            .setParameter(1, bericht).setParameter(2, doel).setParameter(3, status).setParameter(4, pogingen)
            .setParameter(5, volgendePoging).setParameter(6, FOUTTEKST).setParameter(7, aangemaaktOp)
            .setParameter(8, oorzaak?.name).setParameter(9, httpStatus?.toString())
            .executeUpdate()
    }

    private fun lees(vararg parameters: Pair<String, Any>): ValidatableResponse =
        given().filter(contract).header("Authorization", "Bearer $PORTAAL")
            .queryParams(parameters.toMap()).`when`().get(aanmeldingen).then()

    // --- de werklijst van het logboek -----------------------------------------------------------------

    private fun leesWerklijst(vararg parameters: Pair<String, Any>): ValidatableResponse =
        given().filter(contract).header("Authorization", "Bearer $PORTAAL")
            .queryParams(parameters.toMap()).`when`().get(logboekafwijkingen).then()

    @ParameterizedTest
    @EnumSource(LogboekMeting.Waarschuwing::class)
    fun `elke soort afwijking is te lezen volgens de spec`(soort: LogboekMeting.Waarschuwing) {
        leesWerklijst("status" to "OPEN").statusCode(200).body("afwijkingen", hasSize<Any>(0)).body("totalPages", equalTo(0)).body("pageSize", equalTo(20))

        werklijst.bewaar(Logboekafwijking(nu, soort, "aanleveren berichtId=1"))

        leesWerklijst("status" to "OPEN").statusCode(200)
            .body("afwijkingen.soort", equalTo(listOf(soort.name)))
            .body("afwijkingen[0].opgetredenOp", equalTo(nu.toString()))
            .body("afwijkingen[0].betreft", equalTo("aanleveren berichtId=1"))
    }

    @Test
    fun `van de afwijkingen staat de nieuwste eerst, per pagina`() {
        for (i in listOf(2, 0, 1)) werklijst.bewaar(Logboekafwijking(nu.minusSeconds(i * 60L), LogboekMeting.Waarschuwing.OPSLAG_ONZEKER, "g$i"))

        leesWerklijst("status" to "OPEN", "pageSize" to 2).body("afwijkingen.betreft", equalTo(listOf("g0", "g1"))).body("totalElements", equalTo(3)).body("totalPages", equalTo(2))
        leesWerklijst("status" to "OPEN", "page" to 1, "pageSize" to 2).body("afwijkingen.betreft", equalTo(listOf("g2"))).body("page", equalTo(1))
    }

    @Test
    fun `de werklijst vraagt het token van het portaal, en geldige paginering`() {
        assertEquals(401, ruw("/q/beheerportaal/v1/logboekafwijkingen", PLATFORM))
        given().filter(alleenAntwoord).header("Authorization", "Bearer $PORTAAL").`when`().get("$logboekafwijkingen?status=OPEN&pageSize=0").then().statusCode(400)

        for (query in listOf("", "?status=", "?status=open", "?status=OPEN&status=OPEN")) {
            given().filter(alleenAntwoord).header("Authorization", "Bearer $PORTAAL").`when`().get("$logboekafwijkingen$query").then().statusCode(400)
                .body("detail", equalTo("status is verplicht en is een van: OPEN, AFGEHANDELD"))
        }
    }

    // --- wie erbij mag -------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = [PORTAAL, PORTAAL_VOLGEND])
    fun `het huidige en het volgende token geven toegang`(token: String) {
        given().header("Authorization", "Bearer $token").queryParam("status", "MISLUKT")
            .`when`().get(aanmeldingen).then().statusCode(200)
    }

    // Vert.x kiest de route op het genormaliseerde pad. Een toets op het ruwe pad zou het token van de
    // meetgegevens hier doorlaten. HttpClient, omdat RestAssured het pad zelf al normaliseert.
    @ParameterizedTest
    @ValueSource(
        strings = [
            "/q/beheerportaal/v1/aanmeldingen",
            "/q/metrics/../beheerportaal/v1/aanmeldingen",
            "/q/%62eheerportaal/v1/aanmeldingen",
            "/q/metrics/%2e%2e/beheerportaal/v1/aanmeldingen",
            "//q/beheerportaal/v1/aanmeldingen",
            "/q//beheerportaal/v1/aanmeldingen",
            "/q/beheerportaal/v1/bestaat-niet",
        ],
    )
    fun `een token voor de meetgegevens opent de API langs geen enkele schrijfwijze`(pad: String) {
        for (token in listOf(PLATFORM, EXTRA)) assertEquals(401, ruw(pad, token), token)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/q/metrics", "/q/beheerportaal/../metrics", "/q/%6detrics", "/q//metrics"])
    fun `het token van het portaal opent de meetgegevens niet`(pad: String) {
        for (token in listOf(PORTAAL, PORTAAL_VOLGEND)) assertEquals(401, ruw(pad, token), token)
    }

    @Test
    fun `op een onbekend deel van de beheerpoort geldt geen enkel token`() {
        for (token in listOf(PLATFORM, EXTRA, PORTAAL)) assertEquals(401, ruw("/q/iets-anders", token), token)
    }

    private fun ruw(pad: String, token: String): Int {
        val adres = URI.create("http://${aanmeldingen.host}:${aanmeldingen.port}$pad?status=MISLUKT")
        val verzoek = HttpRequest.newBuilder(adres).header("Authorization", "Bearer $token").build()

        return HttpClient.newHttpClient().send(verzoek, HttpResponse.BodyHandlers.discarding()).statusCode()
    }

    @Test
    fun `de applicatiepoort kent de API niet`() {
        given().header("Authorization", "Bearer $PORTAAL")
            .`when`().get("/q/beheerportaal/v1/aanmeldingen?status=MISLUKT").then().statusCode(404)
    }

    // --- wat hij toont -------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3])
    fun `alle aanmeldingen met de gevraagde status komen terug`(aantal: Int) {
        repeat(aantal) { aanmelding() }
        aanmelding(status = "MISLUKT")

        lees("status" to "WACHTEND").statusCode(200)
            .body("aanmeldingen", hasSize<Any>(aantal))
            .body("totalElements", equalTo(aantal))
            .body("totalPages", equalTo(if (aantal == 0) 0 else 1))
    }

    @Test
    fun `gepubliceerd en pas later te publiceren tellen niet als wachtend`() {
        aanmelding(status = "GEPUBLICEERD")
        aanmelding(bericht = bericht(publicatietijdstip = nu.plusSeconds(3_600)))

        lees("status" to "WACHTEND").statusCode(200).body("aanmeldingen", hasSize<Any>(0))
        lees("status" to "MISLUKT").statusCode(200).body("aanmeldingen", hasSize<Any>(0))
    }

    @Test
    fun `wachtend staat op volgorde van wachten, vanaf het moment dat publiceren mocht`() {
        // Eerder aangemaakt, maar pas tien seconden geleden te publiceren: wacht dus het kortst.
        aanmelding(bericht = bericht(nu.minusSeconds(10)), doel = "kort", aangemaaktOp = nu.minusSeconds(3_600))
        aanmelding(doel = "lang", aangemaaktOp = nu.minusSeconds(600))

        lees("status" to "WACHTEND").statusCode(200)
            .body("aanmeldingen.doel", equalTo(listOf("lang", "kort")))
            .body("aanmeldingen[0].wachtSinds", equalTo(nu.minusSeconds(600).toString()))
            .body("aanmeldingen[1].wachtSinds", equalTo(nu.minusSeconds(10).toString()))
    }

    @Test
    fun `bij gelijke wachttijd staat elke aanmelding op precies één pagina, de eerst aangemaakte eerst`() {
        val gelijk = nu.minusSeconds(60)

        repeat(3) { aanmelding(doel = "doel-$it", aangemaaktOp = gelijk) }

        val doelen = (0..2).map { pagina ->
            lees("status" to "WACHTEND", "page" to pagina, "pageSize" to 1).statusCode(200)
                .extract().path<String>("aanmeldingen[0].doel")
        }

        assertEquals(listOf("doel-0", "doel-1", "doel-2"), doelen)
    }

    // Twee aanmeldingen van één bericht: met het nummer van het bericht waren ze gelijk.
    @Test
    fun `het nummer is dat van de rij in de outbox, en de volgende poging staat los van de wachttijd`() {
        val bericht = bericht()

        aanmelding(bericht = bericht, doel = "aanmeld", volgendePoging = nu.plusSeconds(300))
        aanmelding(bericht = bericht, doel = "notificatie", volgendePoging = nu.plusSeconds(600))

        val rijen = QuarkusTransaction.requiringNew().call {
            entityManager.createNativeQuery("SELECT id FROM publicatie_deliveries ORDER BY id").resultList.map { (it as Number).toInt() }
        }

        lees("status" to "WACHTEND").statusCode(200)
            .body("aanmeldingen.id", equalTo(rijen))
            .body("aanmeldingen.volgendePoging", equalTo(listOf(300L, 600L).map { nu.plusSeconds(it).toString() }))
    }

    @Test
    fun `mislukt toont de nieuwste eerst, met oorzaak en status`() {
        aanmelding(doel = "eerste", status = "MISLUKT", pogingen = 1, oorzaak = Mislukoorzaak.TLS_FOUT)
        aanmelding(doel = "tweede", status = "MISLUKT", pogingen = 5, oorzaak = Mislukoorzaak.HTTP_FOUT, httpStatus = 503)

        lees("status" to "MISLUKT").statusCode(200)
            .body("aanmeldingen.doel", equalTo(listOf("tweede", "eerste")))
            .body("aanmeldingen[0].pogingen", equalTo(5))
            .body("aanmeldingen[0].oorzaak", equalTo("HTTP_FOUT"))
            .body("aanmeldingen[0].httpStatus", equalTo(503))
            .body("aanmeldingen[1].oorzaak", equalTo("TLS_FOUT"))
            .body("aanmeldingen[1].containsKey('httpStatus')", equalTo(false))
    }

    // Een ver vooruit aangeleverd bericht heeft een laag nummer, maar kan als laatste mislukken.
    @Test
    fun `mislukt volgt het moment van mislukken, niet dat van aanleveren`() {
        aanmelding(doel = "vroeg-aangeleverd", status = "MISLUKT", volgendePoging = nu)
        aanmelding(doel = "laat-aangeleverd", status = "MISLUKT", volgendePoging = nu.minusSeconds(3_600))

        lees("status" to "MISLUKT").statusCode(200)
            .body("aanmeldingen.doel", equalTo(listOf("vroeg-aangeleverd", "laat-aangeleverd")))
    }

    // Een rij van vóór de kolom: het veld ontbreekt, en is niet null.
    @Test
    fun `een verwijderd bericht staat niet bij mislukt, wel bij wachtend`() {
        val verwijderd = bericht()

        QuarkusTransaction.requiringNew().run {
            entityManager.createNativeQuery("UPDATE berichten SET verwijderd_op = now() WHERE id = ?1").setParameter(1, verwijderd).executeUpdate()
        }

        aanmelding(verwijderd, status = "MISLUKT", pogingen = 3)
        aanmelding(verwijderd, doel = "aanmeld", pogingen = 1)
        aanmelding(status = "MISLUKT", pogingen = 5)

        lees("status" to "MISLUKT").body("totalElements", equalTo(1)).body("aanmeldingen.pogingen", equalTo(listOf(5)))
        lees("status" to "WACHTEND").body("totalElements", equalTo(1)).body("aanmeldingen.pogingen", equalTo(listOf(1)))
    }

    @Test
    fun `zonder vastgelegde oorzaak ontbreekt het veld`() {
        aanmelding(status = "MISLUKT", pogingen = 2)

        lees("status" to "MISLUKT").statusCode(200)
            .body("aanmeldingen", hasSize<Any>(1))
            .body("aanmeldingen[0].containsKey('oorzaak')", equalTo(false))
    }

    // De enum in de spec staat los van die in de code; een nieuwe oorzaak zou anders pas bij een storing falen.
    @ParameterizedTest
    @EnumSource(Mislukoorzaak::class)
    fun `elke oorzaak bestaat in de spec`(oorzaak: Mislukoorzaak) {
        aanmelding(status = "MISLUKT", oorzaak = oorzaak)

        lees("status" to "MISLUKT").statusCode(200).body("aanmeldingen[0].oorzaak", equalTo(oorzaak.name))
    }

    @Test
    fun `ontvanger, onderwerp en fouttekst staan er niet in`() {
        aanmelding(status = "MISLUKT", oorzaak = Mislukoorzaak.HTTP_FOUT, httpStatus = 400)

        lees("status" to "MISLUKT").statusCode(200)
            .body(not(containsString(BSN)))
            .body(not(containsString(ONDERWERP)))
            .body(not(containsString(FOUTTEKST)))
    }

    @Test
    fun `het aantal per bestemming telt over alle pagina's, alleen met de gevraagde status`() {
        repeat(3) { aanmelding(doel = "notificatie", status = "MISLUKT") }
        aanmelding(doel = "aanmeld", status = "MISLUKT")
        aanmelding(doel = "archief")

        lees("status" to "MISLUKT", "pageSize" to 1).statusCode(200)
            .body("aanmeldingen", hasSize<Any>(1)).body("totalElements", equalTo(4))
            .body("bestemmingen.doel", equalTo(listOf("aanmeld", "notificatie"))).body("bestemmingen.aantal", equalTo(listOf(1, 3)))
        lees("status" to "WACHTEND").body("bestemmingen.doel", equalTo(listOf("archief")))
    }

    @Test
    fun `een opnieuw aangeboden aanmelding wacht vanaf haar nieuwe beurt, en na een mislukte poging weer vanaf het begin`() {
        val lang = nu.minusSeconds(86_400)
        val beurt = nu.minusSeconds(30)
        val gepubliceerdOp = nu.minusSeconds(7_200)

        aanmelding(doel = "nieuwe-beurt", aangemaaktOp = lang, volgendePoging = beurt, oorzaak = Mislukoorzaak.TIMEOUT)
        aanmelding(doel = "later", aangemaaktOp = lang, volgendePoging = nu.plusSeconds(3_600))
        aanmelding(doel = "weer-mislukt", aangemaaktOp = lang, pogingen = 1, volgendePoging = nu.plusSeconds(3_600))

        val lijst = lees("status" to "WACHTEND").statusCode(200)
            .body("aanmeldingen.doel", equalTo(listOf("weer-mislukt", "nieuwe-beurt", "later")))
            .body("aanmeldingen[0].wachtSinds", equalTo(gepubliceerdOp.toString()))
            .body("aanmeldingen[1].wachtSinds", equalTo(beurt.toString()))

        assertTrue(Instant.parse(lijst.extract().path("aanmeldingen[2].wachtSinds")) <= Instant.now())

        val oudste = QuarkusTransaction.requiringNew().call { achterstand.telRijen() }.associate { it.doel to it.oudsteSeconden }

        assertTrue(oudste.getValue("nieuwe-beurt") in 30..300, oudste.toString())
        assertEquals(0, oudste.getValue("later"))
        assertTrue(oudste.getValue("weer-mislukt") >= 7_200, oudste.toString())
    }

    @Test
    fun `een pagina bevat alleen zijn eigen deel`() {
        // Niet in de volgorde van wachten aangemaakt, anders slaagt ook een sortering op nummer.
        for (i in listOf(3, 0, 4, 1, 2)) aanmelding(doel = "doel-$i", aangemaaktOp = nu.minusSeconds(600L - i))

        lees("status" to "WACHTEND", "page" to 1, "pageSize" to 2).statusCode(200)
            .body("aanmeldingen.doel", equalTo(listOf("doel-2", "doel-3")))
            .body("page", equalTo(1)).body("pageSize", equalTo(2))
            .body("totalElements", equalTo(5)).body("totalPages", equalTo(3))

        lees("status" to "WACHTEND", "page" to 3, "pageSize" to 2).statusCode(200).body("aanmeldingen", hasSize<Any>(0))
    }

    @Test
    fun `zonder paginagrootte zijn het er twintig`() {
        repeat(21) { aanmelding() }

        lees("status" to "WACHTEND").statusCode(200)
            .body("aanmeldingen", hasSize<Any>(20))
            .body("pageSize", equalTo(20)).body("totalElements", equalTo(21)).body("totalPages", equalTo(2))
    }

    @Test
    fun `de uiterste waarden van de paginering zijn geldig`() {
        lees("status" to "WACHTEND", "page" to 100_000, "pageSize" to 100).statusCode(200)
        lees("status" to "WACHTEND", "page" to 0, "pageSize" to 1).statusCode(200)
    }

    // --- instellingen ---------------------------------------------------------------------------------

    private fun instellingen(vararg meldingen: Instellingmelding): ValidatableResponse {
        val controle = mockk<Instellingencontrole>()
        every { controle.actief() } returns meldingen.toList()
        QuarkusMock.installMockForType(controle, Instellingencontrole::class.java)

        return given().filter(contract).header("Authorization", "Bearer $PORTAAL").`when`().get(instellingen).then().statusCode(200)
    }

    @Test
    fun `zonder meldingen is de lijst leeg en aanwezig`() {
        instellingen().body("meldingen", hasSize<Any>(0))
    }

    @Test
    fun `elke melding heeft zijn code, soort en instelling`() {
        instellingen(*Instellingmelding.entries.toTypedArray())
            .body("meldingen.code", equalTo(Instellingmelding.entries.map { it.code }))
            .body("meldingen.soort", equalTo(Instellingmelding.entries.map { it.soort.name }))
            .body("meldingen.instelling", equalTo(Instellingmelding.entries.map { it.instelling }))
    }

    @Test
    fun `ook de instellingen vragen het token van het portaal`() {
        for (token in listOf(PLATFORM, EXTRA)) assertEquals(401, ruw("/q/beheerportaal/v1/instellingen", token), token)
    }

    // Zonder issuer kan het magazijn niet nagaan wie iets vraagt.
    @Test
    fun `zonder inrichting is het spoor van handelingen dicht`() {
        given().filter(contract).header("Authorization", "Bearer $PORTAAL").header("X-Beheerder-Token", "iets")
            .`when`().get(aanmeldingen.toURI().resolve("handelingen")).then()
            .statusCode(403)
            .body("type", equalTo("urn:fbs:fout:geen-toegang"))
    }

    // --- foutgevallen --------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(
        strings = [
            "anders=1", "status=", "status=wachtend", "status=GEPUBLICEERD", "status=WACHTEND&status=MISLUKT",
            "status=MISLUKT&page=-1", "status=MISLUKT&page=100001", "status=MISLUKT&page=x", "status=MISLUKT&page=",
            "status=MISLUKT&page=99999999999", "status=MISLUKT&pageSize=0", "status=MISLUKT&pageSize=101",
            "status=MISLUKT&pageSize=1&pageSize=2", "status=$BSN", "status=MISLUKT&page=$BSN", "status=MISLUKT&pageSize=$BSN",
        ],
    )
    fun `ongeldige invoer geeft een 400 zonder de invoer te herhalen`(query: String) {
        given().filter(alleenAntwoord).header("Authorization", "Bearer $PORTAAL")
            .`when`().get(URI.create("$aanmeldingen?$query")).then()
            .statusCode(400)
            .contentType("application/problem+json")
            .body("type", equalTo("urn:fbs:fout:ongeldig-verzoek"))
            .body(not(containsString(BSN)))
    }

    // Over een kale socket: elke HTTP-client codeert of weigert zo'n query zelf al.
    @ParameterizedTest
    @ValueSource(strings = ["status=%zz", "status=MISLUKT&page=%", "status=MISLUKT&anders=%4"])
    fun `een query met kapotte codering is een 400 en geen storing`(query: String) {
        val antwoord = Socket(aanmeldingen.host, aanmeldingen.port).use { socket ->
            socket.soTimeout = 10_000
            socket.getOutputStream().write(
                (
                    "GET ${aanmeldingen.path}?$query HTTP/1.1\r\nHost: ${aanmeldingen.host}\r\n" +
                        "Authorization: Bearer $PORTAAL\r\nConnection: close\r\n\r\n"
                    ).toByteArray(),
            )
            socket.getInputStream().readAllBytes().decodeToString()
        }

        assertThat(antwoord, startsWith("HTTP/1.1 400 "))
        assertThat(antwoord, containsString("urn:fbs:fout:ongeldig-verzoek"))
    }

    @Test
    fun `zonder geldig token is het antwoord een kale 401 volgens de spec`() {
        given().filter(alleenAntwoord).queryParam("status", "MISLUKT")
            .`when`().get(aanmeldingen).then()
            .statusCode(401)
            .header("WWW-Authenticate", equalTo("Bearer"))
            .body(equalTo(""))
    }

    @ParameterizedTest
    @ValueSource(strings = ["POST", "PUT", "DELETE", "PATCH"])
    fun `elke andere methode is een 405 met Allow`(methode: String) {
        given().header("Authorization", "Bearer $PORTAAL").`when`().request(methode, aanmeldingen).then()
            .statusCode(405)
            .header("Allow", equalTo("GET"))
            .contentType("application/problem+json")
    }

    @Test
    fun `een onbekend pad onder de API is een 404 als problem`() {
        given().header("Authorization", "Bearer $PORTAAL")
            .`when`().get(aanmeldingen.toURI().resolve("bestaat-niet")).then()
            .statusCode(404)
            .contentType("application/problem+json")
            .header("API-Version", equalTo("0.6.0"))
    }

    // Een kolomwaarde die de code niet kent, laat de query slagen en de omzetting falen.
    @Test
    fun `een onverwachte fout is gemaskeerd, met een id`() {
        aanmelding(status = "MISLUKT")

        QuarkusTransaction.requiringNew().run {
            entityManager.createNativeQuery("UPDATE publicatie_deliveries SET laatste_oorzaak = 'ONZIN'").executeUpdate()
        }

        lees("status" to "MISLUKT").statusCode(500)
            .contentType("application/problem+json")
            .body("type", equalTo("urn:fbs:fout:interne-fout"))
            .body("instance", startsWith("urn:uuid:"))
            .body(not(containsString("ONZIN")))
    }

    // --- contract en headers -------------------------------------------------------------------------

    @Test
    fun `de strenge headers staan erop, ook al staat de API onder het beheerpad`() {
        lees("status" to "MISLUKT").statusCode(200)
            .header("Content-Security-Policy", startsWith("default-src 'none'"))
            .header("X-Content-Type-Options", equalTo("nosniff"))
            .header("Cache-Control", equalTo("no-store"))
            .header("API-Version", equalTo("0.6.0"))
    }

    @Test
    fun `het gepubliceerde document is de geschreven spec`() {
        val gepubliceerd = given().header("Authorization", "Bearer $PORTAAL").`when`().get(spec).then()
            .statusCode(200).contentType("application/json").extract().asString()
        val geschreven = checkNotNull(javaClass.classLoader.getResourceAsStream(SPEC)).use { ObjectMapper(YAMLFactory()).readTree(it) }

        assertEquals(geschreven, ObjectMapper().readTree(gepubliceerd))
    }

    @Test
    fun `de publieke spec noemt de API niet`() {
        given().`when`().get("/openapi.json").then().statusCode(200).body(not(containsString("beheerportaal")))
    }

    class MetTokens : QuarkusTestProfile {
        override fun getConfigOverrides(): Map<String, String> = mapOf(
            "quarkus.scheduler.enabled" to "false",
            "fbs.beheerpoort.token" to PLATFORM,
            "fbs.beheerpoort.extra-token" to EXTRA,
            "fbs.beheerportaal.token" to PORTAAL,
            "fbs.beheerportaal.token-volgend" to PORTAAL_VOLGEND,
        )
    }

    private companion object {
        const val SPEC = "beheerportaal/berichtenmagazijn-beheerportaal-api.yaml"

        const val PLATFORM = "test-platform-token"
        const val EXTRA = "test-extra-token"
        const val PORTAAL = "test-portaal-token"
        const val PORTAAL_VOLGEND = "test-portaal-token-volgend"

        const val BSN = "999993653"
        const val ONDERWERP = "Herkenbaar onderwerp"
        const val FOUTTEKST = "HTTP 400 van notificatie: naam Jansen onbekend"

        val contract = OpenApiValidationFilter(OpenApiInteractionValidator.createFor(SPEC).withBasePathOverride("/q/beheerportaal/v1").build())

        /** Voor verzoeken die met opzet ongeldig zijn: alleen het antwoord hoeft te kloppen. */
        val alleenAntwoord = OpenApiValidationFilter(
            OpenApiInteractionValidator.createFor(SPEC).withBasePathOverride("/q/beheerportaal/v1")
                .withLevelResolver(LevelResolver.create().withLevel("validation.request", ValidationReport.Level.IGNORE).build())
                .build(),
        )
    }
}
