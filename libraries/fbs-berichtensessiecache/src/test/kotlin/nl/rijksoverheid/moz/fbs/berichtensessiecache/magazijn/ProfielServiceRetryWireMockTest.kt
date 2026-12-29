package nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn

import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.post
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.http.Fault
import com.github.tomakehurst.wiremock.stubbing.Scenario
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceFoutException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * WireMock-scenario-tests voor @Retry-gedrag op [ProfielServiceClient].
 *
 * Verifiëert:
 * - C: CONNECTION_RESET_BY_PEER (ProcessingException) wordt geretryed en bij succes op de
 *   tweede poging levert de resolver een resultaat op.
 * - D: 5xx (WebApplicationException) wordt NIET geretryed; de upstream ontvangt exact
 *   1 verzoek, conform de KDoc-belofte ("geen retry-storm op deterministisch antwoord").
 */
@QuarkusTest
@TestProfile(WireMockProfielServiceTestProfile::class)
@QuarkusTestResource(WireMockProfielServiceResource::class)
@QuarkusTestResource(WireMockMagazijnResource::class)
class ProfielServiceRetryWireMockTest {

    @Inject
    internal lateinit var resolver: MagazijnResolver

    private val wireMock get() = WireMockProfielServiceResource.server!!

    @BeforeEach
    fun resetStubs() {
        wireMock.resetAll()
    }

    // ── C: @Retry op ProcessingException werkt ───────────────────────────

    @Test
    fun `ProcessingException wordt geretryd en levert eventueel succes op`() {
        // Eerste aanroep: verbinding verbroken → ProcessingException → @Retry
        wireMock.stubFor(
            post(urlEqualTo("/api/profielservice/v1/partij"))
                .inScenario("retry-na-tcp-reset")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
                .willSetStateTo("recovered"),
        )

        // Tweede aanroep (retry): succesvolle respons met lege voorkeuren.
        wireMock.stubFor(
            post(urlEqualTo("/api/profielservice/v1/partij"))
                .inScenario("retry-na-tcp-reset")
                .whenScenarioStateIs("recovered")
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""{"voorkeuren": []}"""),
                ),
        )

        val result = resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(20))

        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `aanhoudende ProcessingException doet maximaal 3 upstream-calls (1 + 2 retries)`() {
        // Regressie-vangnet voor @Retry(maxRetries = 2): zonder count-assert kan een
        // herconfiguratie naar maxRetries=5 of een retry-storm ongezien doorgaan.
        wireMock.stubFor(
            post(urlEqualTo("/api/profielservice/v1/partij"))
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)),
        )

        assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(20))
        }

        // 1 originele call + maxRetries=2 retries = 3 upstream-calls totaal.
        wireMock.verify(3, postRequestedFor(urlEqualTo("/api/profielservice/v1/partij")))
    }

    @Test
    fun `een antwoord dat in de body afbreekt wordt niet geretryd, want het kan ook stilgevallen zijn`() {
        wireMock.stubFor(
            post(urlEqualTo("/api/profielservice/v1/partij"))
                .willReturn(aResponse().withStatus(200).withFault(Fault.MALFORMED_RESPONSE_CHUNK)),
        )

        assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(20))
        }

        wireMock.verify(1, postRequestedFor(urlEqualTo("/api/profielservice/v1/partij")))
    }

    // ── E: abortOn JsonProcessingException — malformed JSON 1 upstream call ──

    @ParameterizedTest
    @ValueSource(strings = ["{niet-valide-json", "x999993653 niet gevonden", """{"voorkeuren": pietersen@example.nl}"""])
    fun `malformed JSON wordt niet geretryd, is geen storing van het netwerk en staat niet in de log`(body: String) {
        // Parse-fout is deterministisch; retry = upstream verspillen + retry-storm-risico.
        wireMock.stubFor(
            post(urlEqualTo("/api/profielservice/v1/partij"))
                .willReturn(
                    aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(body),
                ),
        )

        val (fout, log) = Logvanger().use { vanger ->
            val fout = assertThrows(ProfielServiceFoutException::class.java) {
                resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(20))
            }

            fout to vanger.tekst()
        }

        assertEquals(ProfielServiceFoutException.Categorie.MALFORMED, fout.categorie)
        assertTrue("onleesbaar antwoord (status=200)" in log, log)
        listOf("niet-valide", "999993653", "pietersen").forEach { invoer -> assertFalse(invoer in log, invoer) }
        wireMock.verify(1, postRequestedFor(urlEqualTo("/api/profielservice/v1/partij")))
    }

    // ── D: 5xx wordt niet geretryd — exactly 1 upstream call ─────────────

    @Test
    fun `5xx wordt niet geretryd (geen retry-storm)`() {
        wireMock.stubFor(
            post(urlEqualTo("/api/profielservice/v1/partij"))
                .willReturn(aResponse().withStatus(500)),
        )

        assertThrows(ProfielServiceFoutException::class.java) {
            resolver.resolve(Bsn("999993653")).await().atMost(Duration.ofSeconds(20))
        }

        // Precies 1 upstream-aanroep; geen retry bij deterministisch 5xx-antwoord.
        wireMock.verify(1, postRequestedFor(urlEqualTo("/api/profielservice/v1/partij")))
    }
}
