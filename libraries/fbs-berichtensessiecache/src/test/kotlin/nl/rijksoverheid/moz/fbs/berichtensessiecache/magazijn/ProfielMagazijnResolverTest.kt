package nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Kvk
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.kern.identificatie.Rsin
import nl.rijksoverheid.moz.fbs.common.profiel.DienstResponse
import nl.rijksoverheid.moz.fbs.common.profiel.IdentificatieResponse
import nl.rijksoverheid.moz.fbs.common.profiel.PartijRequest
import nl.rijksoverheid.moz.fbs.common.profiel.PartijResponse
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceClient
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceFoutException
import nl.rijksoverheid.moz.fbs.common.profiel.ScopeResponse
import nl.rijksoverheid.moz.fbs.common.profiel.VoorkeurResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MockedDependenciesProfile
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijninschrijving
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import java.io.IOException
import java.net.URI
import java.time.Duration

@QuarkusTest
@TestProfile(MockedDependenciesProfile::class)
class ProfielMagazijnResolverTest {

    private val profielClient = mockk<ProfielServiceClient>()

    // magazijnId == afzender-OIN (register-conventie).
    private val oinA = "00000001003214345000"
    private val oinB = "00000001823288444000"

    // Echte factory + stub-register i.p.v. mockk: MockK kan de Oin-value-class niet
    // synthesiseren tijdens matcher-recording (`any<Oin>()` triggert de validerende
    // constructor met dummy-waarden → DomainValidationException). Subclass overschrijft
    // createClient zodat geen Quarkus-CDI-context nodig is voor de REST-client-builder.
    private val factory = object : MagazijnClientFactory(
        register = stubRegister(oinA, oinB),
        connectTimeoutMs = 2000L,
        readTimeoutMs = 12000L,
        tlsRegistry = testTlsRegistry(),
    ) {
        override fun createClient(inschrijving: Magazijninschrijving): MagazijnClient = mockk()
    }.also { it.init() }

    // Korte inner-timeout (2s) in unit-tests: prod-defaults zou tests vertragen
    // bij hangende mocks; bestaande `await().atMost(Duration.ofSeconds(2))` matcht.
    // cacheTtlSeconds=0 schakelt de Caffeine-cache effectief uit: per-test isolatie
    // op exact-N-Profiel-calls blijft deterministisch.
    private val resolver = ProfielMagazijnResolver(profielClient, factory, innerTimeoutSeconds = 2L, cacheTtlSeconds = 0L, cacheMaxSize = 100L)

    private fun stubRegister(vararg oins: String): Magazijnregister {
        val inschrijvingen = oins.map { Magazijninschrijving(Oin(it), URI.create("http://test-$it"), naam = "Magazijn A") }

        return object : Magazijnregister {
            override fun alle(): Collection<Magazijninschrijving> = inschrijvingen
            override fun voorOin(oin: Oin): Magazijninschrijving? = inschrijvingen.firstOrNull { it.oin == oin }
        }
    }

    @Test
    fun `BSN met 1 OIN-match levert 1 magazijn`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox",
                    waarde = "true",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000"))),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(setOf(oinA), result)
    }

    @Test
    fun `BSN met 2 OIN-matches levert 2 magazijnen`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    "OntvangViaBerichtenbox", "true",
                    scopes = listOf(
                        ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000")),
                        ScopeResponse(partij = IdentificatieResponse("OIN", "00000001823288444000")),
                    ),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(setOf(oinA, oinB), result)
    }

    @Test
    fun `BSN met scope-OIN buiten config-lijst gooit configDrift exception`() {
        // 100% drift: alle opt-in OINs zijn onbekend bij magazijn-config → CONFIG_DRIFT.
        // Caller (service) emit dan OPHALEN_FOUT i.p.v. silent empty-result.
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    "OntvangViaBerichtenbox", "true",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("OIN", "99999999999999999999"))),
                ),
            ),
        )
        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }
        assertEquals(ProfielServiceFoutException.Categorie.CONFIG_DRIFT, ex.categorie)
    }

    @Test
    fun `BSN met voorkeur false levert lege set`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    "OntvangViaBerichtenbox", "false",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000"))),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `BSN met case-variant TRUE en Ja is opt-in`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    "OntvangViaBerichtenbox", "TRUE",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000"))),
                ),
                VoorkeurResponse(
                    "OntvangViaBerichtenbox", "Ja",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("OIN", "00000001823288444000"))),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(setOf(oinA, oinB), result)
    }

    @Test
    fun `BSN met YES is geen opt-in`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    "OntvangViaBerichtenbox", "YES",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000"))),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `BSN met lege voorkeuren levert lege set`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(voorkeuren = emptyList())
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `BSN met andere voorkeurType wordt genegeerd`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    "WebsiteTaal", "nl",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000"))),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `BSN met scope-identificatieType KVK wordt genegeerd`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    "OntvangViaBerichtenbox", "true",
                    scopes = listOf(ScopeResponse(partij = IdentificatieResponse("KVK", "12345678"))),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `OIN-ontvanger skipt Profiel-call en levert alle magazijnen`() {
        val result = resolver.resolve(Oin("00000001003214345000")).await().atMost(Duration.ofSeconds(2))
        assertEquals(setOf(oinA, oinB), result)
        verify(exactly = 0) { profielClient.getPartij(any()) }
    }

    @Test
    fun `RSIN-ontvanger gebruikt RSIN-pad in Profiel-call`() {
        every { profielClient.getPartij(PartijRequest("RSIN", "002564440")) } returns PartijResponse(voorkeuren = emptyList())
        resolver.resolve(Rsin("002564440")).await().atMost(Duration.ofSeconds(2))
        verify(exactly = 1) { profielClient.getPartij(PartijRequest("RSIN", "002564440")) }
    }

    @Test
    fun `KVK-ontvanger gebruikt KVK-pad in Profiel-call`() {
        every { profielClient.getPartij(PartijRequest("KVK", "12345678")) } returns PartijResponse(voorkeuren = emptyList())
        resolver.resolve(Kvk("12345678")).await().atMost(Duration.ofSeconds(2))
        verify(exactly = 1) { profielClient.getPartij(PartijRequest("KVK", "12345678")) }
    }

    @Test
    fun `404 met het partij-niet-gevonden-antwoord levert lege set zonder fout`() {
        stub404(
            """
            {
              "type": "about:blank",
              "title": "Partij niet gevonden",
              "status": 404,
              "detail": "Geen partij gevonden voor het opgegeven identificatienummer."
            }
            """.trimIndent(),
        )

        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))

        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `404 zonder herkenbaar antwoord telt als storing en niet als opt-out`() {
        // Een kale 404 komt van een verkeerd pad of een tussenliggende voorziening. Als opt-out
        // gelezen zou die de berichtenbox stil leegmaken; daarom de veilige kant: storing.
        stub404(body = null)

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertEquals(404, ex.httpStatus)
    }

    @Test
    fun `404 met een ander problem-antwoord telt als storing`() {
        stub404("""{"type":"about:blank","title":"Contactgegeven niet gevonden","status":404}""")

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertEquals(404, ex.httpStatus)
    }

    @ParameterizedTest
    @MethodSource("onleesbareBodies")
    fun `404 waarvan de body niet te lezen is telt als storing`(leesfout: RuntimeException) {
        // Een al geconsumeerde respons gooit IllegalStateException; een onbekende charset in
        // de Content-Type levert een IllegalArgumentException uit de body-reader. Beide zijn
        // "niet herkenbaar" en mogen géén opt-out worden — en ook geen ONVERWACHT, want dan
        // zou een upstream-defect als onze eigen bug gealarmeerd worden.
        stubFout(status = 404, leesfout = leesfout)

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertEquals(404, ex.httpStatus)
    }

    @ParameterizedTest
    @ValueSource(ints = [401, 403, 500, 503])
    fun `de opt-out-body op een andere status blijft een storing`(status: Int) {
        // Regressie-guard op de volgorde van de foutafhandeling: zou de body-herkenning
        // ooit vóór de statuscontrole komen, dan maakte een auth-misser of een upstream-crash
        // met deze body stilletjes een lege berichtenbox.
        stubFout(status, body = """{"type":"about:blank","title":"Partij niet gevonden","status":404}""")

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertEquals(status, ex.httpStatus)
    }

    /** 404-respons met [body] als problem+json; `null` = een respons zonder body. */
    private fun stub404(body: String?) = stubFout(status = 404, body = body)

    /**
     * Foutrespons met [status]. Levert [body] bij het uitlezen, of werpt [leesfout] wanneer
     * die gegeven is — zo dekt één helper zowel "body aanwezig/afwezig" als "onleesbaar".
     */
    private fun stubFout(status: Int, body: String? = null, leesfout: RuntimeException? = null) {
        val response = mockk<Response>()

        every { response.status } returns status
        // WebApplicationException leest statusInfo bij het opbouwen van zijn message.
        every { response.statusInfo } returns Response.Status.fromStatusCode(status)

        if (leesfout != null) {
            every { response.readEntity(String::class.java) } throws leesfout
        } else {
            every { response.readEntity(String::class.java) } returns body
        }

        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws WebApplicationException(response)
    }

    companion object {

        @JvmStatic
        fun onleesbareBodies() = listOf(
            IllegalStateException("entity al gelezen"),
            IllegalArgumentException("onbekende charset in Content-Type"),
            ProcessingException("body-reader faalde"),
        )
    }

    @Test
    fun `500 van Profiel werpt UPSTREAM_ERROR met httpStatus`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws WebApplicationException(Response.status(500).build())

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertEquals(500, ex.httpStatus)
    }

    @Test
    fun `403 van Profiel werpt UPSTREAM_ERROR met httpStatus (niet-404 = infra-fout, niet lege set)`() {
        // Regressie-guard: 401/403/405 mogen NOOIT in het 404-emptySet-pad vallen (silent
        // failure: auth-fout zou dan "geen voorkeuren" worden). Assert dus expliciet de
        // categorie + httpStatus, niet alleen het exception-type.
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws WebApplicationException(Response.status(403).build())

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertEquals(403, ex.httpStatus)
    }

    @Test
    fun `401 van Profiel werpt UPSTREAM_ERROR met httpStatus (auth-misser)`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws WebApplicationException(Response.status(401).build())

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertEquals(401, ex.httpStatus)
    }

    @Test
    fun `een antwoord dat geen partij oplevert, is onleesbaar en geen netwerkfout`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws ProcessingException("leeg antwoord")

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.MALFORMED, ex.categorie)
    }

    @Test
    fun `Mutiny TimeoutException wordt gemapt op ProfielServiceFoutException timeout`() {
        // Het ifNoItem(18s)-pad in de resolver levert deze TimeoutException op
        // bij een hangende upstream — de happy path daarvoor zelf testen vergt
        // een 18s WireMock-delay (te duur in CI). Hier valideren we alleen dat
        // de mapping naar `timeout()` werkt; de timing zelf wordt door
        // bestaande Mutiny-tests gedekt.
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws io.smallrye.mutiny.TimeoutException()

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertTrue(ex.message!!.contains("timeout"), "Was: ${ex.message}")
        assertTrue(ex.cause is io.smallrye.mutiny.TimeoutException, "Cause: ${ex.cause}")
    }

    @Test
    fun `NullPointerException uit client wraps als ProfielServiceFoutException onverwacht`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws NullPointerException("client interne NPE")

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertNotNull(ex.cause)
        assertTrue(ex.cause is NullPointerException, "Cause moet NPE zijn: ${ex.cause}")
        assertTrue(ex.message!!.contains("onverwacht"), "Was: ${ex.message}")
    }

    @Test
    fun `ProcessingException met JsonProcessingException cause routes naar malformed`() {
        val cause = com.fasterxml.jackson.core.JsonParseException(null, "bad json")
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws jakarta.ws.rs.ProcessingException(cause)

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertTrue(ex.message!!.contains("onleesbare JSON-respons"), "Was: ${ex.message}")
    }

    @Test
    fun `ProcessingException met IOException cause routes naar netwerk`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws jakarta.ws.rs.ProcessingException(IOException("conn reset"))

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertTrue(ex.message!!.contains("netwerkfout"), "Was: ${ex.message}")
    }

    @Test
    fun `scope met alleen dienst (partij null) wordt genegeerd`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox",
                    waarde = "true",
                    scopes = listOf(
                        ScopeResponse(partij = null, dienst = DienstResponse(id = 42, beschrijving = "X")),
                    ),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `onleesbare upstream-OIN wordt defensief overgeslagen zonder exception`() {
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox",
                    waarde = "true",
                    scopes = listOf(
                        ScopeResponse(partij = IdentificatieResponse("OIN", "NOT-AN-OIN")),
                        ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000")),
                    ),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(setOf(oinA), result)
    }

    @Test
    fun `geldige onbekende OIN naast geldige match levert alleen het bekende magazijn (drift-skip zonder exception)`() {
        // Eén opt-in OIN is geldig van formaat maar onbekend bij magazijn-config (driftSkip),
        // de andere matcht magazijn-a. result is niet leeg → géén CONFIG_DRIFT-exception;
        // alleen het bekende magazijn wordt geleverd. Pint de partiële-skip-tak vast — die
        // verschilt van zowel 100%-drift (alles onbekend → exception) als van het ongeldig-
        // formaat-pad (`NOT-AN-OIN`, andere teller).
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox", waarde = "true",
                    scopes = listOf(
                        ScopeResponse(partij = IdentificatieResponse("OIN", "99999999999999999999")),
                        ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000")),
                    ),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(setOf(oinA), result)
    }

    @Test
    fun `alle opt-in OINs ongeldig formaat gooit CONFIG_DRIFT (upstream-data-issue pad)`() {
        // Tellers-pad: ongeldig=N, driftSkips=0 → exception én log-tekst "Upstream-
        // data-issue" (niet "Config-drift"). Onderscheid is alleen in log; productie
        // moet wel CONFIG_DRIFT-categorie gooien zodat caller eenduidig kan handelen.
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox", waarde = "true",
                    scopes = listOf(
                        ScopeResponse(partij = IdentificatieResponse("OIN", "BAD-1")),
                        ScopeResponse(partij = IdentificatieResponse("OIN", "BAD-2")),
                    ),
                ),
            ),
        )
        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }
        assertEquals(ProfielServiceFoutException.Categorie.CONFIG_DRIFT, ex.categorie)
    }

    @Test
    fun `mixed pad (ongeldig + driftSkip + 0 valid) gooit CONFIG_DRIFT`() {
        // Combinatie van beide skip-redenen → totaal>0, result.isEmpty() → exception.
        // Triggert eerste tak (driftSkips>0) met ongeldig-counter in log-format.
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox", waarde = "true",
                    scopes = listOf(
                        ScopeResponse(partij = IdentificatieResponse("OIN", "BAD-FORMAT")),
                        ScopeResponse(partij = IdentificatieResponse("OIN", "99999999999999999999")),
                    ),
                ),
            ),
        )
        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }
        assertEquals(ProfielServiceFoutException.Categorie.CONFIG_DRIFT, ex.categorie)
    }

    @Test
    fun `WebApplicationException zonder Response (status null) werpt UPSTREAM_ERROR met httpStatus null`() {
        // Null-status sub-pad van de WAE-tak: een WAE waarvan getResponse() null is mag NIET in
        // de 404-emptySet-tak of de 4xx-tak vallen (die laatste zou een NPE op `status in 400..499`
        // riskeren), maar in de else-tak → upstreamError(null). Pint "geen status = mogelijke
        // eigen bug, niet stil leeg" vast.
        val waeZonderResponse = object : WebApplicationException("geen response") {
            override fun getResponse(): Response? = null
        }
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } throws waeZonderResponse

        val ex = assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        }

        assertEquals(ProfielServiceFoutException.Categorie.UPSTREAM_ERROR, ex.categorie)
        assertNull(ex.httpStatus)
    }

    @Test
    fun `CRLF in ongeldige upstream-OIN wordt defensief overgeslagen en levert de geldige match`() {
        // Exerceert het sanitisatiepad end-to-end: de CRLF-bevattende OIN is ongeldig van formaat
        // en wordt overgeslagen (gesanitiseerd gelogd), de geldige OIN bepaalt het resultaat.
        every { profielClient.getPartij(PartijRequest("BSN", "999993653")) } returns PartijResponse(
            voorkeuren = listOf(
                VoorkeurResponse(
                    voorkeurType = "OntvangViaBerichtenbox", waarde = "true",
                    scopes = listOf(
                        ScopeResponse(partij = IdentificatieResponse("OIN", "12345\r\nINJECTED-LOGLINE")),
                        ScopeResponse(partij = IdentificatieResponse("OIN", "00000001003214345000")),
                    ),
                ),
            ),
        )
        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(2))
        assertEquals(setOf(oinA), result)
    }

    @Test
    fun `veiligLogFragment neutraliseert control- en line-separator-chars en kapt af op 24 tekens`() {
        // Directe guard op de log-sanitisatie-invariant, los van het log-pad: CR/LF/NUL én de
        // Unicode line/paragraph separators (U+2028/U+2029) → '?', en max 24 tekens zodat een
        // buggy of vijandige upstream geen log-injectie of onbegrensde regel kan plaatsen.
        val ruw = "ab\r\ncd\u0000ef\u2028gh\u2029ij" + "X".repeat(40)

        val veilig = ProfielMagazijnResolver.veiligLogFragment(ruw)

        assertEquals(24, veilig.length)
        assertTrue(
            veilig.none { it == '\r' || it == '\n' || it == '\u0000' || it == '\u2028' || it == '\u2029' },
            "Geen rauwe control-/separator-chars in: '$veilig'",
        )
        assertTrue(veilig.startsWith("ab??cd?ef?gh?ij"), "Was: '$veilig'")
    }
}
