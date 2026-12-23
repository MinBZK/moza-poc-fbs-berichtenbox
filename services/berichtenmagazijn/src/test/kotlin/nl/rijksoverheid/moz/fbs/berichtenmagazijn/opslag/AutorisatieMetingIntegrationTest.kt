package nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag

import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.response.Response
import io.restassured.specification.RequestSpecification
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieDeliveryRepository
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import java.io.File
import java.net.URL
import java.time.Instant
import java.util.UUID

/** Via HTTP, zodat elk pad dat een bericht opent of wijzigt aantoonbaar langs de teller komt. */
@QuarkusTest
class AutorisatieMetingIntegrationTest {

    enum class Handeling(val eigenaarStatus: Int) {
        BERICHT(200) {
            override fun doe(verzoek: RequestSpecification, id: UUID): Response = verzoek.get("/api/v1/berichten/$id")
        },

        // De bijlage bestaat niet: de ontvanger-check gaat daaraan vooraf en telt dus wel.
        BIJLAGE(404) {
            override fun doe(verzoek: RequestSpecification, id: UUID): Response =
                verzoek.get("/api/v1/berichten/$id/bijlagen/${UUID.randomUUID()}")
        },

        STATUS(200) {
            override fun doe(verzoek: RequestSpecification, id: UUID): Response =
                verzoek.contentType("application/merge-patch+json").body("""{"gelezen": true}""").patch("/api/v1/berichten/$id")
        },

        VERWIJDEREN(204) {
            override fun doe(verzoek: RequestSpecification, id: UUID): Response = verzoek.delete("/api/v1/berichten/$id")
        }, ;

        abstract fun doe(verzoek: RequestSpecification, id: UUID): Response
    }

    @Inject
    lateinit var berichten: BerichtRepository

    @Inject
    lateinit var bijlagen: BijlageRepository

    @Inject
    lateinit var statussen: BerichtStatusRepository

    @Inject
    lateinit var deliveries: PublicatieDeliveryRepository

    @Inject
    lateinit var registry: MeterRegistry

    @TestHTTPResource(value = "/metrics", management = true)
    lateinit var meetgegevens: URL

    @BeforeEach
    fun clean() {
        QuarkusTransaction.requiringNew().run {
            deliveries.deleteAll()
            statussen.deleteAll()
            bijlagen.deleteAll()
            berichten.deleteAll()
        }
    }

    private fun aantal(uitkomst: String): Double =
        registry.get("fbs.autorisatie.besluit").tag("uitkomst", uitkomst).counter().count()

    private fun bericht(): UUID {
        val nu = Instant.now()
        val bericht = Bericht(
            berichtId = UUID.randomUUID(),
            afzender = Oin("00000001003214345000"),
            ontvanger = Bsn(EIGENAAR),
            onderwerp = "X",
            inhoud = "x",
            tijdstipOntvangst = nu,
            publicatietijdstip = nu,
        )

        QuarkusTransaction.requiringNew().run { berichten.save(bericht) }

        return bericht.berichtId
    }

    private fun als(bsn: String) = given().header("X-Ontvanger", "BSN:$bsn").`when`()

    @ParameterizedTest
    @EnumSource(Handeling::class)
    fun `een andere ontvanger telt als geweigerd`(handeling: Handeling) {
        val id = bericht()
        val geweigerd = aantal("geweigerd")
        val toegestaan = aantal("toegestaan")

        assertEquals(403, handeling.doe(als(ANDER), id).statusCode)

        assertEquals(geweigerd + 1, aantal("geweigerd"))
        assertEquals(toegestaan, aantal("toegestaan"))
    }

    @ParameterizedTest
    @EnumSource(Handeling::class)
    fun `de eigen ontvanger telt als toegestaan`(handeling: Handeling) {
        val id = bericht()
        val geweigerd = aantal("geweigerd")
        val toegestaan = aantal("toegestaan")

        assertEquals(handeling.eigenaarStatus, handeling.doe(als(EIGENAAR), id).statusCode)

        assertEquals(toegestaan + 1, aantal("toegestaan"))
        assertEquals(geweigerd, aantal("geweigerd"))
    }

    // Er is geen bericht om de ontvanger mee te vergelijken; een 404 is geen weigering.
    @ParameterizedTest
    @EnumSource(Handeling::class)
    fun `een onbekend bericht telt niet`(handeling: Handeling) {
        val geweigerd = aantal("geweigerd")
        val toegestaan = aantal("toegestaan")

        assertEquals(404, handeling.doe(als(EIGENAAR), UUID.randomUUID()).statusCode)

        assertEquals(geweigerd, aantal("geweigerd"))
        assertEquals(toegestaan, aantal("toegestaan"))
    }

    // Lezen meldt een verwijderd bericht als onbekend, nog vóór de check; wijzigen toetst eerst de ontvanger.
    @ParameterizedTest
    @CsvSource(
        "BERICHT, $ANDER, 404, 0, 0",
        "STATUS, $ANDER, 403, 1, 0",
        "STATUS, $EIGENAAR, 410, 0, 1",
    )
    fun `een verwijderd bericht telt alleen als de ontvanger getoetst is`(
        handeling: Handeling,
        ontvanger: String,
        status: Int,
        extraGeweigerd: Int,
        extraToegestaan: Int,
    ) {
        val id = bericht()

        assertEquals(204, Handeling.VERWIJDEREN.doe(als(EIGENAAR), id).statusCode)

        val geweigerd = aantal("geweigerd")
        val toegestaan = aantal("toegestaan")

        assertEquals(status, handeling.doe(als(ontvanger), id).statusCode)

        assertEquals(geweigerd + extraGeweigerd, aantal("geweigerd"))
        assertEquals(toegestaan + extraToegestaan, aantal("toegestaan"))
    }

    private fun scrape(): String = given().`when`().get(meetgegevens).then().statusCode(200).extract().asString()

    // Een padfilter dat niets raakt, geeft stil een leeg paneel.
    @Test
    fun `het padfilter van de panelen dekt lijst, bericht en bijlage`() {
        als(EIGENAAR).get("/api/v1/berichten").then().statusCode(200)
        listOf(Handeling.BERICHT, Handeling.BIJLAGE).forEach { it.doe(als(EIGENAAR), UUID.randomUUID()) }

        val filters = Regex("""uri=~\\"(/berichten[^"\\]*)\\"""")
            .findAll(File("../../beheer/dashboards/berichtenmagazijn.json").readText())
            .map { Regex(it.groupValues[1]) }
            .toList()
        val paden = Regex("""uri="([^"]*)"""").findAll(scrape()).map { it.groupValues[1] }.toSet()

        assertTrue(filters.isNotEmpty(), "geen padfilter in het dashboard")

        for (pad in listOf("/berichten", "/berichten/{berichtId}", "/berichten/{berichtId}/bijlagen/{bijlageId}")) {
            assertTrue(pad in paden, "$pad ontbreekt in $paden")
            assertTrue(filters.all { it.matches(pad) }, "$pad valt buiten een filter")
        }
    }

    @Test
    fun `een weigering laat geen ontvanger of bericht-id achter in de meetgegevens`() {
        val id = bericht()

        Handeling.entries.forEach { assertEquals(403, it.doe(als(ANDER), id).statusCode, it.name) }

        val tekst = scrape()

        assertTrue(
            tekst.lines().any { it.startsWith("fbs_autorisatie_besluit_total{") && "uitkomst=\"geweigerd\"" in it },
            "de teller hoort in de meetgegevens te staan",
        )
        listOf(EIGENAAR, ANDER, id.toString()).forEach { assertFalse(it in tekst, "$it staat in de meetgegevens") }
    }

    private companion object {
        const val EIGENAAR = "999993653"
        const val ANDER = "123456782"
    }
}
