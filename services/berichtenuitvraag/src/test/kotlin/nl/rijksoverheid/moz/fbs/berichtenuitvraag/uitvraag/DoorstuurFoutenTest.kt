package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import com.sun.net.httpserver.HttpExchange
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Bericht
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.time.Instant
import java.util.UUID

/** Onder welke soort een fout telt die de echte REST-client geeft: wat hij gooit, staat nergens vast. */
@QuarkusTest
@TestProfile(DoorstuurFoutenTest.KorteTimeout::class)
@QuarkusTestResource(value = BijlageMagazijnStub::class, restrictToAnnotatedClass = true)
@Timeout(60)
class DoorstuurFoutenTest {

    class KorteTimeout : QuarkusTestProfile {
        private val basis = MockSessiecacheProfile()

        override fun getEnabledAlternatives(): Set<Class<*>> = basis.enabledAlternatives

        override fun getConfigOverrides(): Map<String, String> = basis.configOverrides + mapOf(
            "magazijn-router.read-timeout" to "PT1S",
            // Poort 1 luistert niet: de connection wordt geweigerd.
            "magazijnen.\"$ONBEREIKBAAR\".url" to "http://localhost:1",
            "magazijnen.\"$ONBEREIKBAAR\".naam" to "Onbereikbaar magazijn",
        )
    }

    @Inject
    lateinit var sessiecache: MockSessiecache

    @Inject
    lateinit var registry: MeterRegistry

    @BeforeEach
    @AfterEach
    fun reset() {
        BijlageMagazijnStub.reset()
        sessiecache.reset()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("antwoorden")
    fun `een bericht openen telt onder de soort die het magazijn gaf`(
        @Suppress("UNUSED_PARAMETER") geval: String,
        gedrag: (HttpExchange) -> Unit,
        status: Int,
        uitkomst: String,
    ) {
        BijlageMagazijnStub.gedrag = gedrag

        assertEquals(mapOf(uitkomst to 1.0), erbij(BijlageMagazijnStub.OIN) { open(BijlageMagazijnStub.OIN, "", status) })
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bijlageAntwoorden")
    fun `een bijlage downloaden telt onder de soort die het magazijn gaf`(
        @Suppress("UNUSED_PARAMETER") geval: String,
        gedrag: (HttpExchange) -> Unit,
        status: Int,
        uitkomst: String,
    ) {
        BijlageMagazijnStub.gedrag = gedrag

        assertEquals(
            mapOf(uitkomst to 1.0),
            erbij(BijlageMagazijnStub.OIN) { open(BijlageMagazijnStub.OIN, "/bijlagen/${UUID.randomUUID()}", status) },
        )
    }

    @Test
    fun `een magazijn dat de connection weigert, telt als onbereikbaar`() {
        assertEquals(mapOf("onbereikbaar" to 1.0), erbij(ONBEREIKBAAR) { open(ONBEREIKBAAR, "", 502) })
        assertEquals(mapOf("onbereikbaar" to 1.0), erbij(ONBEREIKBAAR) { open(ONBEREIKBAAR, "/bijlagen/${UUID.randomUUID()}", 502) })
    }

    private fun open(magazijnId: String, vervolg: String, status: Int) {
        val berichtId = UUID.randomUUID()

        sessiecache.zet(
            Bericht(
                berichtId = berichtId,
                afzender = magazijnId,
                afzenderNaam = "Stubmagazijn",
                ontvanger = Bsn("999990019"),
                onderwerp = "X",
                publicatietijdstip = Instant.parse("2026-05-26T10:00:00Z"),
                magazijnId = magazijnId,
                aantalBijlagen = 0,
            ),
        )

        given()
            .header("X-Ontvanger", "BSN:999990019")
            .header("X-Sessie", sessiecache.sessieVoor("BSN:999990019"))
            .`when`().get("/api/v1/berichten/$berichtId$vervolg?magazijnId=$magazijnId")
            .then().statusCode(status)
    }

    /** De uitkomsten die tijdens [actie] bij dit magazijn bijkwamen; elk ervan heeft ook een duur. */
    private fun erbij(magazijnId: String, actie: () -> Unit): Map<String, Double> {
        fun tellers() = registry.find("fbs.magazijn.doorsturen").tag("magazijn", magazijnId).counters()
            .associate { it.id.getTag("uitkomst").orEmpty() to it.count() }

        fun duren() = registry.get("fbs.magazijn.doorsturen.duur").tag("magazijn", magazijnId).timer().count()

        val vooraf = tellers()
        val durenVooraf = duren()

        actie()

        val erbij = tellers().mapValues { (uitkomst, aantal) -> aantal - vooraf.getValue(uitkomst) }.filterValues { it != 0.0 }

        assertEquals(erbij.values.sum(), (duren() - durenVooraf).toDouble(), "elke uitkomst hoort een duur te hebben")

        return erbij
    }

    private companion object {
        const val ONBEREIKBAAR = "00000009900000001481"

        fun antwoord(status: Int, body: String = "", type: String = "application/json"): (HttpExchange) -> Unit = { exchange ->
            exchange.responseHeaders.add("Content-Type", type)
            exchange.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.length.toLong())

            if (body.isNotEmpty()) exchange.responseBody.write(body.toByteArray())
        }

        val TRAAG: (HttpExchange) -> Unit = {
            Thread.sleep(2_000)
            antwoord(200, """{"inhoud":"te laat"}""")(it)
        }

        val WEG: (HttpExchange) -> Unit = { throw BijlageMagazijnStub.Afbreken() }

        @JvmStatic
        fun antwoorden(): List<Arguments> = listOf(
            Arguments.of("tekst", antwoord(200, """{"inhoud":"Tekst"}"""), 200, "geslaagd"),
            Arguments.of("lege tekst", antwoord(200, """{"inhoud":" "}"""), 502, "foutantwoord"),
            Arguments.of("204 zonder body", antwoord(204), 502, "foutantwoord"),
            Arguments.of("een kale null", antwoord(200, "null"), 502, "foutantwoord"),
            Arguments.of("kapotte JSON", antwoord(200, "{"), 502, "foutantwoord"),
            Arguments.of("een ander mediatype", antwoord(200, "<html>", "text/html"), 502, "foutantwoord"),
            Arguments.of("404", antwoord(404), 404, "geweigerd"),
            Arguments.of("500", antwoord(500), 502, "foutantwoord"),
            Arguments.of("te traag", TRAAG, 502, "timeout"),
            Arguments.of("connection verbroken", WEG, 502, "onbereikbaar"),
        )

        @JvmStatic
        fun bijlageAntwoorden(): List<Arguments> = listOf(
            Arguments.of("bijlage", antwoord(200, "%PDF", "application/pdf"), 200, "geslaagd"),
            Arguments.of("302", antwoord(302), 502, "foutantwoord"),
            Arguments.of("404", antwoord(404), 404, "geweigerd"),
            Arguments.of("503", antwoord(503), 502, "foutantwoord"),
            Arguments.of("te traag", TRAAG, 502, "timeout"),
            Arguments.of("connection verbroken", WEG, 502, "onbereikbaar"),
        )
    }
}
