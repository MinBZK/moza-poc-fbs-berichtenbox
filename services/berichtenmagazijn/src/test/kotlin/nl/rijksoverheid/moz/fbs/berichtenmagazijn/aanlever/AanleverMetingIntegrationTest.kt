package nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever

import io.micrometer.core.instrument.MeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusMock
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.inject.Inject
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtRepository
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.validatie.MockProfielServiceClient
import nl.rijksoverheid.moz.fbs.common.profiel.PartijResponse
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceClient
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.ConnectException
import java.net.Socket
import java.net.URL

/** Via HTTP: het tellen zit op de Vert.x-laag, en de helft van de uitkomsten ontstaat vóór de resource. */
@QuarkusTest
class AanleverMetingIntegrationTest {

    @Inject
    lateinit var registry: MeterRegistry

    @Inject
    @RestClient
    lateinit var profielClient: ProfielServiceClient

    @TestHTTPResource
    lateinit var adres: URL

    @TestHTTPResource(value = "/metrics", management = true)
    lateinit var meetgegevens: URL

    private val profiel: MockProfielServiceClient
        get() = profielClient as MockProfielServiceClient

    @AfterEach
    fun herstelProfiel() {
        profiel.antwoordSupplier = { _, _ -> MockProfielServiceClient.defaultPartij(afzenderOin = AFZENDER) }
    }

    private fun tellers(): Map<String, Double> =
        registry.find("fbs.aanlevering").counters().associate { it.id.getTag("uitkomst")!! to it.count() }

    private fun controles(): Map<String, Long> =
        registry.find("fbs.aanlevering.toestemmingscontrole").timers().associate { it.id.getTag("uitkomst")!! to it.count() }

    /** Eén verzoek telt precies één keer, en alleen onder [uitkomst]; `null` = telt niet. */
    private fun assertTelt(uitkomst: String?, controle: String? = null, verzoek: () -> Unit) {
        val voor = tellers()
        val controlesVoor = controles()

        verzoek()

        assertEquals(voor.mapValues { (label, aantal) -> if (label == uitkomst) aantal + 1 else aantal }, tellers())
        assertEquals(
            controlesVoor.mapValues { (label, aantal) -> if (label == controle) aantal + 1 else aantal },
            controles(),
        )
    }

    private fun payload(ontvanger: String = """{"type": "BSN", "waarde": "$ONTVANGER"}""", bijlagen: String = "[]") = """
        {
          "afzender": "$AFZENDER",
          "ontvanger": $ontvanger,
          "onderwerp": "$ONDERWERP",
          "inhoud": "Test",
          "bijlagen": $bijlagen
        }
    """.trimIndent()

    private fun leverAan(body: String = payload(), pad: String = PAD): Int =
        given().contentType(ContentType.JSON).body(body).`when`().post(pad).statusCode

    @ParameterizedTest
    @ValueSource(strings = [PAD, "$PAD/"])
    fun `een opgeslagen bericht`(pad: String) {
        assertTelt("opgeslagen", controle = "toegestaan") { assertEquals(201, leverAan(pad = pad)) }
    }

    // Voor een organisatie als ontvanger is er geen toestemmingscontrole, dus ook geen duur.
    @Test
    fun `een bericht aan een organisatie meet geen toestemmingscontrole`() {
        val organisatie = """{"type": "OIN", "waarde": "00000001003214345001"}"""

        assertTelt("opgeslagen") { assertEquals(201, leverAan(payload(organisatie))) }
    }

    @Test
    fun `een bijlage van een ander type dan pdf`() {
        val bijlage = """[{"naam": "a.png", "mimeType": "image/png", "inhoud": "AAAA"}]"""

        assertTelt("technische_controle") { assertEquals(400, leverAan(payload(bijlagen = bijlage))) }
    }

    @Test
    fun `een ontvanger zonder toestemming voor deze afzender`() {
        profiel.antwoordSupplier = { _, _ -> PartijResponse(voorkeuren = emptyList()) }

        assertTelt("geen_toestemming", controle = "geweigerd") { assertEquals(403, leverAan()) }
    }

    // Bean Validation, Jackson en de domeincontrole wijzen elk op een andere plek af.
    @ParameterizedTest
    @ValueSource(strings = ["{}", "{", """{"type": "BSN", "waarde": "123456789"}"""])
    fun `ongeldige invoer`(invoer: String) {
        val body = if ("waarde" in invoer) payload(invoer) else invoer

        assertTelt("ongeldige_invoer") { assertEquals(400, leverAan(body)) }
    }

    // Over een kale socket: Quarkus antwoordt op de Content-Length, nog vóór de body verstuurd is.
    @Test
    fun `een te groot bericht`() {
        assertTelt("te_groot") {
            Socket(adres.host, adres.port).use { socket ->
                socket.soTimeout = 5_000
                socket.getOutputStream().write(
                    "POST $PAD HTTP/1.1\r\nHost: ${adres.host}\r\nContent-Type: application/json\r\nContent-Length: 50000000\r\n\r\n"
                        .toByteArray(),
                )

                assertEquals("HTTP/1.1 413 Request Entity Too Large", socket.getInputStream().bufferedReader().readLine())
            }
        }
    }

    // Een 403 van de Profiel-service gaat ongewijzigd door, maar is geen weigering van de ontvanger.
    @Test
    fun `een Profiel-service die het magazijn weigert, is geen ontbrekende toestemming`() {
        profiel.antwoordSupplier = { _, _ -> throw WebApplicationException(403) }

        assertTelt("toestemming_onbekend", controle = "mislukt") { assertEquals(403, leverAan()) }
    }

    @Test
    fun `een onbereikbare Profiel-service`() {
        profiel.antwoordSupplier = { _, _ -> throw ProcessingException(ConnectException("connection refused")) }

        assertTelt("toestemming_onbekend", controle = "mislukt") { assertEquals(500, leverAan()) }
    }

    private fun opslagGooit(fout: Throwable) {
        val repository = mockk<BerichtRepository>(relaxed = true)
        every { repository.save(any<Bericht>()) } throws fout
        QuarkusMock.installMockForType(repository, BerichtRepository::class.java)
    }

    @Test
    fun `een open circuit is een tijdelijke weigering`() {
        opslagGooit(CircuitBreakerOpenException("circuit open (test)"))

        assertTelt("tijdelijk_geweigerd", controle = "toegestaan") { assertEquals(503, leverAan()) }
    }

    @Test
    fun `een storing in de opslag is een interne fout`() {
        opslagGooit(IllegalStateException("storing (test)"))

        assertTelt("interne_fout", controle = "toegestaan") { assertEquals(500, leverAan()) }
    }

    @Test
    fun `een ander verzoek telt niet`() {
        assertTelt(null) {
            assertEquals(405, given().`when`().get(PAD).statusCode)
            assertEquals(404, given().contentType(ContentType.JSON).body("{}").`when`().post("$PAD/bestaat-niet").statusCode)
        }
    }

    @Test
    fun `de meetgegevens noemen geen ontvanger en geen inhoud`() {
        assertEquals(201, leverAan())

        val tekst = given().`when`().get(meetgegevens).then().statusCode(200).extract().asString()

        listOf(ONTVANGER, ONDERWERP).forEach { assertFalse(it in tekst, "$it staat in de meetgegevens") }
    }

    private companion object {
        const val PAD = "/api/v1/aanleveringen"
        const val AFZENDER = "00000001003214345000"
        const val ONTVANGER = "999993653"
        const val ONDERWERP = "onderwerp-7f3a"
    }
}
