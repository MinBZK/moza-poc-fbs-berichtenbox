package nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld

import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured
import io.restassured.RestAssured.given
import io.smallrye.mutiny.Multi
import jakarta.inject.Inject
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.SessiecacheException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Bericht
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.SessieGebeurtenis
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag.MockSessiecache
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.Socket
import java.net.URL
import java.time.Instant
import java.util.UUID

/** Elke aanmelding is op de beheerpoort terug te vinden bij haar afzender, met de uitkomst en zonder ontvanger. */
@QuarkusTest
@TestProfile(AanmeldMockProfile::class)
class AanmeldMetingIntegrationTest {

    // Relatief aan het beheer-root-pad (`/q`), dus `/q/metrics`.
    @TestHTTPResource(value = "/metrics", management = true)
    lateinit var meetgegevens: URL

    @Inject
    lateinit var sessiecache: MockSessiecache

    @Inject
    lateinit var dedup: MockAanmeldDeduplicatie

    @BeforeEach
    fun reset() {
        sessiecache.reset()
        dedup.reset()
    }

    @Test
    fun `geaccepteerd telt per afzender, bijgeschreven en dubbel apart`() {
        val id = "evt-${UUID.randomUUID()}"

        val erbij = erbij {
            meldAan(event(id = id), 202)
            meldAan(event(id = id), 202)
            meldAan(event(id = id), 202)
            meldAan(event(id = id, afzender = BELASTINGDIENST), 202)
        }

        assertEquals(
            mapOf(
                aanmelding(RVO, "geaccepteerd") to 3.0,
                aanmelding(BELASTINGDIENST, "geaccepteerd") to 1.0,
                verwerking("bijgeschreven") to 2.0,
                verwerking("dubbel") to 2.0,
            ),
            erbij,
        )
    }

    @Test
    fun `zonder opgehaalde lijst telt een aanmelding als geen_lijst`() {
        sessiecache.schrijfFouten.add(SessiecacheException.GeenLijstInCache("geen lijst"))

        assertEquals(
            mapOf(aanmelding(RVO, "geaccepteerd") to 1.0, verwerking("geen_lijst") to 1.0),
            erbij { meldAan(event(), 202) },
        )
    }

    @Test
    fun `een storing in de deduplicatie telt als mislukt en niet als geweigerd`() {
        dedup.fout = WebApplicationException("redis down", 503)

        assertEquals(mapOf(aanmelding(RVO, "mislukt") to 1.0), erbij { meldAan(event(), 503) })
    }

    @Test
    fun `een storing in de opslag telt als mislukt`() {
        sessiecache.schrijfFouten.add(SessiecacheException.Onbereikbaar("weg"))

        assertEquals(mapOf(aanmelding(RVO, "mislukt") to 1.0), erbij { meldAan(event(), 503) })
    }

    @Test
    fun `een bericht dat de opslag afkeurt, telt als geweigerd`() {
        sessiecache.schrijfFouten.add(SessiecacheException.OngeldigeInvoer("te lang"))

        assertEquals(
            mapOf(aanmelding(RVO, "geweigerd") to 1.0, weigering("ongeldige_gegevens") to 1.0),
            erbij { meldAan(event(), 400) },
        )
    }

    @ParameterizedTest(name = "{0}: {3}")
    @MethodSource("weigeringen")
    fun `een weigering telt bij haar afzender en haar reden`(
        @Suppress("UNUSED_PARAMETER") geval: String,
        body: String,
        afzender: String,
        reden: String,
    ) {
        assertEquals(
            mapOf(aanmelding(afzender, "geweigerd") to 1.0, weigering(reden) to 1.0),
            erbij { meldAan(body, 400) },
        )
    }

    @Test
    fun `een verkeerd mediatype telt als onleesbaar`() {
        val erbij = erbij {
            given().contentType("text/plain").body("x").`when`().post("/api/v1/aanmeldingen").then().statusCode(415)
        }

        assertEquals(mapOf(aanmelding("onbekend", "geweigerd") to 1.0, weigering("onleesbaar") to 1.0), erbij)
    }

    @Test
    fun `een te grote body telt als te_groot`() {
        val erbij = erbij { assertEquals("HTTP/1.1 413", kondigTeGroteBodyAan().take(12)) }

        assertEquals(mapOf(aanmelding("onbekend", "geweigerd") to 1.0, weigering("te_groot") to 1.0), erbij)
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3])
    fun `alleen een bijgekomen bericht telt als doorgezet naar een open berichtenbox`(aantal: Int) {
        val sessie = sessiecache.sessieVoor()
        val bijgekomen = List(aantal) { SessieGebeurtenis.BerichtBijgekomen(bericht()) }

        sessiecache.volgGebeurtenissen = Multi.createFrom().iterable(
            listOf(SessieGebeurtenis.VolgenGestart, SessieGebeurtenis.Hartslag) + bijgekomen +
                SessieGebeurtenis.BerichtVerwijderd(RVO, UUID.randomUUID()),
        )

        val erbij = erbij {
            given()
                .header("X-Ontvanger", "BSN:$BSN")
                .header("X-Sessie", sessie)
                .header("Accept", "text/event-stream")
                .`when`().get("/api/v1/berichten/_volgen")
                .then().statusCode(200)
                .extract().asString()
        }

        assertEquals(if (aantal == 0) emptyMap() else mapOf("fbs_aanmelding_doorgezet_total" to aantal.toDouble()), erbij)
    }

    @Test
    fun `de ontvanger, het bericht en een vrij gekozen afzender komen niet in de meetgegevens`() {
        val berichtId = UUID.randomUUID()

        meldAan(event(berichtId = berichtId), 202)
        meldAan(event(berichtId = berichtId, afzender = ONBEKENDE_OIN), 400)
        // Een aanleveraar die per ongeluk een BSN als afzender stuurt.
        meldAan(event(berichtId = berichtId, afzender = BSN), 400)

        val tekst = scrape()

        assertFalse(BSN in tekst, "BSN in de meetgegevens")
        assertFalse(berichtId.toString() in tekst, "bericht-id in de meetgegevens")
        assertFalse(ONBEKENDE_OIN in tekst, "een OIN buiten het register is geen label")
    }

    /** De aanmeldreeksen die tijdens [actie] opliepen, met hoeveel. */
    private fun erbij(actie: () -> Unit): Map<String, Double> {
        val voor = reeksen()

        actie()

        return reeksen().mapValues { (reeks, waarde) -> waarde - (voor[reeks] ?: 0.0) }.filterValues { it != 0.0 }
    }

    private fun reeksen(): Map<String, Double> = scrape().lines()
        .filter { it.startsWith("fbs_aanmelding") }
        .associate { regel ->
            val labels = Regex("(afzender|uitkomst|reden|verwerking)=\"([^\"]*)\"").findAll(regel)
                .associate { it.groupValues[1] to it.groupValues[2] }

            (listOf(regel.substringBefore('{')) + labels.toSortedMap().values).joinToString(" ") to
                regel.substringAfterLast(' ').toDouble()
        }

    private fun scrape(): String = given().`when`().get(meetgegevens).then().statusCode(200).extract().asString()

    /**
     * Alleen de headers, over een kale socket: de dienst weigert al op de `Content-Length` en sluit de
     * connection. Een HTTP-client die dan nog verstuurt, kan het verzoek zelf opnieuw aanbieden, en dan
     * telt de dienst terecht meer dan één aanmelding.
     */
    private fun kondigTeGroteBodyAan(): String = Socket("localhost", RestAssured.port).use { socket ->
        socket.soTimeout = 10_000
        socket.getOutputStream().write(
            (
                "POST /api/v1/aanmeldingen HTTP/1.1\r\nHost: localhost\r\n" +
                    "Content-Type: application/cloudevents+json\r\nContent-Length: $TE_GROTE_BODY\r\n\r\n"
                ).toByteArray(),
        )

        socket.getInputStream().bufferedReader().readLine()
    }

    private fun meldAan(body: String, status: Int) {
        given()
            .contentType("application/cloudevents+json")
            .body(body)
            .`when`().post("/api/v1/aanmeldingen")
            .then().statusCode(status)
    }

    private companion object {
        const val RVO = "00000000000000100000"
        const val BELASTINGDIENST = "00000001823288444000"
        const val ONBEKENDE_OIN = "00000001003214345000"
        const val BSN = "999990019"

        /** Net boven `quarkus.http.limits.max-body-size` (2M). */
        const val TE_GROTE_BODY = 2 * 1024 * 1024 + 1

        fun aanmelding(afzender: String, uitkomst: String) = "fbs_aanmelding_total $afzender $uitkomst"

        fun verwerking(soort: String) = "fbs_aanmelding_geaccepteerd_total $soort"

        fun weigering(reden: String) = "fbs_aanmelding_geweigerd_total $reden"

        @JvmStatic
        fun weigeringen(): List<Arguments> = listOf(
            Arguments.of("kapotte JSON", "{", "onbekend", "onleesbaar"),
            Arguments.of("verkeerde specversion", event(specversion = "0.3"), RVO, "ongeldige_envelop"),
            Arguments.of("geen data", """{"id":"1","source":"urn:nld:x","specversion":"1.0","type":"$TYPE"}""", "onbekend", "ongeldige_envelop"),
            Arguments.of("ongeldige ontvanger", event(ontvanger = "123456789"), RVO, "ongeldige_gegevens"),
            Arguments.of("geen onderwerp", event(onderwerp = ""), RVO, "ongeldige_gegevens"),
            Arguments.of("afzender geen OIN", event(afzender = "geen-oin"), "onbekend", "ongeldige_gegevens"),
            Arguments.of("afzender niet ingeschreven", event(afzender = ONBEKENDE_OIN), "onbekend", "onbekende_afzender"),
        )

        const val TYPE = "nl.rijksoverheid.fbs.bericht.gepubliceerd"

        fun event(
            id: String = "evt-${UUID.randomUUID()}",
            berichtId: UUID = UUID.randomUUID(),
            afzender: String = RVO,
            specversion: String = "1.0",
            ontvanger: String = BSN,
            onderwerp: String = "Onderwerp",
        ) = """
            {
              "id": "$id",
              "source": "urn:nld:oin:$RVO:systeem:fbs-magazijn",
              "specversion": "$specversion",
              "type": "$TYPE",
              "data": {
                "berichtId": "$berichtId",
                "afzender": "$afzender",
                "ontvanger": { "type": "BSN", "waarde": "$ontvanger" },
                "onderwerp": "$onderwerp",
                "publicatietijdstip": "2026-06-04T10:00:00Z"
              }
            }
        """.trimIndent()

        fun bericht() = Bericht(
            berichtId = UUID.randomUUID(),
            afzender = RVO,
            afzenderNaam = "RVO",
            ontvanger = Bsn(BSN),
            onderwerp = "Nieuwe beschikking",
            publicatietijdstip = Instant.parse("2026-09-21T10:00:00Z"),
            magazijnId = RVO,
            aantalBijlagen = 0,
        )
    }
}
