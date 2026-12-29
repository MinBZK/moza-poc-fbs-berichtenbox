package nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten

import com.fasterxml.jackson.core.JsonParseException
import io.mockk.every
import io.mockk.mockk
import io.netty.handler.codec.DecoderException
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.smallrye.mutiny.TimeoutException
import io.vertx.core.http.HttpClosedException
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import java.time.Duration
import javax.net.ssl.SSLException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnAggregatieBulkhead
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnCircuitBreaker
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnClient
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnClientFactory
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnFault
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnPaginaLezer
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnResolver
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.testTlsRegistry
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.SessieRegister
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnResponseOverflow
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijninschrijving
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import nl.rijksoverheid.moz.fbs.testhulp.AfbrekendeServer
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * Direct-tests op `classifyMagazijnFault`, `logMagazijnFault` en `isAfbreking` — buiten de end-to-end
 * SSE-pipeline om. Pinnen alle enum-takken inclusief edge-cases (WAE met null Response,
 * status onder 300, 3xx) en cause-walking via geneste exceptions.
 */
@QuarkusTest
@TestProfile(MockedDependenciesProfile::class)
class ClassifyMagazijnFaultTest {

    private val service = BerichtensessiecacheService(
        mockk<BerichtenCache>(),
        mockk<MagazijnClientFactory>(),
        mockk<BerichtValidator>(relaxed = true),
        mockk<MagazijnResolver>(relaxed = true),
        innerTimeoutSeconds = 2L,
        outerAwaitSeconds = 3L,
        paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
        magazijnQueryTimeoutSeconds = 10L,
        magazijnReadTimeoutMs = 12000L,
        cacheAwaitTimeoutSeconds = 5L,
        bulkhead = MagazijnAggregatieBulkhead(maxConcurrent = 20, maxParallelPerRonde = 20, maxWachttijdMs = 15000L),
        circuitBreaker = MagazijnCircuitBreaker(drempel = 3, openSeconds = 30L),
        sessies = mockk<SessieRegister>(),
        aggregationLockTtl = java.time.Duration.ofMinutes(2),
    ).also { it.valideerTimeouts() }

    @ParameterizedTest
    @EnumSource(MagazijnFault::class)
    internal fun `geen enkele fout zet zijn melding in de log`(fault: MagazijnFault) {
        val fout = ProcessingException("antwoord voor 999993653", IllegalStateException("oorzaak 999993653"))

        val log = Logvanger().use { vanger ->
            service.logMagazijnFault(fout, "00000001823288444000", "Magazijn A", fault)
            vanger.tekst()
        }

        assertTrue("00000001823288444000" in log, log)

        // Een overgeslagen magazijn is geen fout en logt er dus geen; elke andere houdt zijn type.
        if (fault != MagazijnFault.CIRCUIT_OPEN) assertTrue(ProcessingException::class.java.name in log, log)

        herkenbareDelen("999993653").forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
    }

    @ParameterizedTest
    @ValueSource(ints = [301, 403, 503])
    fun `een http-fout noemt de status in de log`(status: Int) {
        val fout = WebApplicationException(Response.status(status).build())

        val log = Logvanger().use { vanger ->
            service.logMagazijnFault(fout, "00000001823288444000", "Magazijn A", service.classifyMagazijnFault(fout))
            vanger.tekst()
        }

        assertTrue("(status=$status)" in log, log)
    }

    @Test
    fun `een antwoord met een ander mediatype heet niet onbereikbaar`() {
        val log = logVan(ProcessingException("Response could not be mapped to type"))

        assertTrue("gaf een antwoord dat niet te verwerken is" in log, log)
        assertFalse("niet bereikbaar" in log, log)
    }

    @Test
    fun `een verbindingsfout en een annulering heten wel onbereikbaar`() {
        listOf(
            ProcessingException(java.net.ConnectException("refused")),
            java.util.concurrent.CancellationException("weg"),
        ).forEach { fout ->
            val log = logVan(fout)

            assertTrue("niet bereikbaar" in log, log)
        }
    }

    private fun logVan(fout: Throwable): String = Logvanger().use { vanger ->
        service.logMagazijnFault(fout, "00000001823288444000", "Magazijn A", service.classifyMagazijnFault(fout))

        vanger.tekst()
    }

    @Test
    fun `TimeoutException direct = TIMEOUT`() {
        assertEquals(MagazijnFault.TIMEOUT, service.classifyMagazijnFault(TimeoutException()))
    }

    @Test
    fun `MagazijnResponseOverflow direct = OVERFLOW`() {
        assertEquals(MagazijnFault.OVERFLOW, service.classifyMagazijnFault(MagazijnResponseOverflow()))
    }

    @Test
    fun `JsonProcessingException direct = MALFORMED`() {
        assertEquals(MagazijnFault.MALFORMED, service.classifyMagazijnFault(JsonParseException(null, "oeps")))
    }

    @Test
    fun `ProcessingException met JPE-cause = MALFORMED`() {
        assertEquals(
            MagazijnFault.MALFORMED,
            service.classifyMagazijnFault(ProcessingException(JsonParseException(null, "oeps"))),
        )
    }

    @Test
    fun `diep-geneste JPE (CompletionException-achtige wrap) = MALFORMED`() {
        val diep = RuntimeException("outer", RuntimeException("middle", JsonParseException(null, "diep")))
        assertEquals(MagazijnFault.MALFORMED, service.classifyMagazijnFault(diep))
    }

    @Test
    fun `ConnectException direct = NETWORK`() {
        assertEquals(MagazijnFault.NETWORK, service.classifyMagazijnFault(java.net.ConnectException("refused")))
    }

    @Test
    fun `ProcessingException zonder cause = NETWORK`() {
        assertEquals(MagazijnFault.NETWORK, service.classifyMagazijnFault(ProcessingException("net")))
    }

    /** Met een echte socket, omdat de client per moment van wegvallen een ander type fout geeft. */
    @ParameterizedTest
    @ValueSource(
        strings = [
            "HTTP/1.1 200 OK\r\nContent-Type: applic",
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500\r\n\r\n{\"berichten\": [",
        ],
    )
    fun `een magazijn dat midden in de headers of de body stopt = NETWORK, ook diep gewrapt`(begin: String) =
        assertStoring(begin, "verbrak de verbinding vóór het einde van zijn antwoord")

    @ParameterizedTest
    @ValueSource(
        strings = [
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\nZZ\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length: abc\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n2\r\n{}XX\r\n",
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n2\n{}\n0\n\n",
            "HTTP/1.1 abc OK\r\n\r\n",
            "HTTP/9.9 200 OK\r\nContent-Length: 2\r\n\r\n{}",
            "onzin\r\n\r\n",
        ],
    )
    fun `een magazijn dat ongeldige HTTP stuurt = NETWORK, en geen eigen fout`(begin: String) =
        assertStoring(begin, "stuurde geen geldige HTTP")

    private fun assertStoring(begin: String, reden: String) {
        val fout = AfbrekendeServer(begin).use { server ->
            val client = QuarkusRestClientBuilder.newBuilder().baseUri(server.url).build(MagazijnClient::class.java)

            assertThrows<RuntimeException> { client.getBerichten("BSN:999993653", null, 0, 20) }
        }

        listOf(fout, RuntimeException(RuntimeException(fout))).forEach { variant ->
            assertEquals(MagazijnFault.NETWORK, service.classifyMagazijnFault(variant), "$variant")

            val log = logVan(variant)

            assertTrue(reden in log, log)
            assertFalse("niet bereikbaar" in log, log)
        }
    }

    @Test
    fun `een TLS-fout tijdens de body = NETWORK`() {
        val fout = DecoderException(SSLException("bad record MAC"))

        assertEquals(MagazijnFault.NETWORK, service.classifyMagazijnFault(fout))

        val log = logVan(fout)

        assertTrue("op de TLS-laag niet te lezen" in log, log)
    }

    /** De read-timeout stopt zodra de headers binnen zijn; daarna is er alleen de grens op stilstand. */
    @Test
    fun `een magazijn dat na de headers stilvalt houdt de aanroep niet vast, en = NETWORK`() {
        val fout = AfbrekendeServer(HALF_ANTWOORD, valtStil = true).use { server ->
            val register = mockk<Magazijnregister> {
                every { alle() } returns listOf(Magazijninschrijving(Oin("00000001823288444000"), server.url, "Magazijn A"))
            }

            val factory = MagazijnClientFactory(register, 2000, READ_TIMEOUT_MS, testTlsRegistry()).apply { init() }
            val client = factory.getAllClients().values.single()

            assertTimeoutPreemptively<RuntimeException>(Duration.ofSeconds(10)) {
                val start = System.nanoTime()
                val fout = assertThrows<RuntimeException> { client.getBerichten("BSN:999993653", null, 0, 20) }

                // Ruim ná de read-timeout, anders heet een traag magazijn een verbroken connection.
                assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() >= READ_TIMEOUT_MS * 3 / 2)

                fout
            }
        }

        assertEquals(MagazijnFault.NETWORK, service.classifyMagazijnFault(fout), "$fout")
    }

    @Test
    fun `een afgebroken antwoord gaat voor een status, maar niet voor een timeout`() {
        val gesloten = HttpClosedException("Connection was closed")

        assertEquals(
            MagazijnFault.NETWORK,
            service.classifyMagazijnFault(WebApplicationException(gesloten, Response.status(200).build())),
        )
        assertEquals(MagazijnFault.TIMEOUT, service.classifyMagazijnFault(TimeoutException().apply { initCause(gesloten) }))
    }

    @Test
    fun `CancellationException = NETWORK (annulering is geen INTERNAL_BUG)`() {
        assertEquals(
            MagazijnFault.NETWORK,
            service.classifyMagazijnFault(java.util.concurrent.CancellationException("cancelled")),
        )
    }

    @Test
    fun `WebApplicationException 500 = HTTP_5XX`() {
        assertEquals(
            MagazijnFault.HTTP_5XX,
            service.classifyMagazijnFault(WebApplicationException(Response.status(500).build())),
        )
    }

    @Test
    fun `WebApplicationException 403 = HTTP_4XX`() {
        assertEquals(
            MagazijnFault.HTTP_4XX,
            service.classifyMagazijnFault(WebApplicationException(Response.status(403).build())),
        )
    }

    @Test
    fun `WebApplicationException zonder bruikbare status = INTERNAL_BUG`() {
        // Raw WAE("oeps") zonder Response heeft status=500 (default), valt onder HTTP_5XX.
        // Maar handmatig-geconstrueerde WAE met null response geeft status=0 → INTERNAL_BUG.
        val wae = object : WebApplicationException("raw") {
            override fun getResponse(): Response? = null
        }
        assertEquals(MagazijnFault.INTERNAL_BUG, service.classifyMagazijnFault(wae))
    }

    /**
     * Een 3xx die als fout terugkomt betekent dat de client de doorverwijzing niet volgde: het
     * magazijn staat op een ander adres dan geconfigureerd. Een eigen fault, zodat het log de
     * werkelijke oorzaak noemt in plaats van een 4xx die er niet is.
     */
    @ParameterizedTest
    @ValueSource(ints = [300, 301, 302, 307, 308, 399])
    fun `WebApplicationException met 3xx = HTTP_3XX (magazijn staat elders, geen eigen bug)`(status: Int) {
        assertEquals(
            MagazijnFault.HTTP_3XX,
            service.classifyMagazijnFault(WebApplicationException(Response.status(status).build())),
        )
    }

    @Test
    fun `WebApplicationException met status onder 300 = INTERNAL_BUG`() {
        // Een 2xx die als fout terugkomt kan geen upstream-signaal zijn; dan zit de fout bij ons.
        assertEquals(
            MagazijnFault.INTERNAL_BUG,
            service.classifyMagazijnFault(WebApplicationException(Response.status(299).build())),
        )
    }

    @Test
    fun `NullPointerException = INTERNAL_BUG`() {
        assertEquals(MagazijnFault.INTERNAL_BUG, service.classifyMagazijnFault(NullPointerException("npe")))
    }

    @Test
    fun `IllegalStateException = INTERNAL_BUG`() {
        assertEquals(MagazijnFault.INTERNAL_BUG, service.classifyMagazijnFault(IllegalStateException("oeps")))
    }

    @Test
    fun `WAE met 500-status diep gewrapt = HTTP_5XX (cause-walking)`() {
        val wae = WebApplicationException(Response.status(500).build())
        val diep = RuntimeException("outer", wae)
        assertEquals(MagazijnFault.HTTP_5XX, service.classifyMagazijnFault(diep))
    }

    // --- isAfbreking: normaal gedrag mag geen storingsmelding opleveren ---

    @Test
    fun `CancellationException is een afbreking`() {
        assertTrue(service.isAfbreking(java.util.concurrent.CancellationException("client weg")))
    }

    @Test
    fun `InterruptedException is een afbreking`() {
        assertTrue(service.isAfbreking(InterruptedException("pod gaat uit")))
    }

    @Test
    fun `een diep gewrapte annulering is een afbreking`() {
        val diep = RuntimeException("outer", RuntimeException("middle", java.util.concurrent.CancellationException("weg")))

        assertTrue(service.isAfbreking(diep))
    }

    @Test
    fun `een gewone fout is geen afbreking`() {
        assertFalse(service.isAfbreking(IllegalStateException("redis stuk")))
        assertFalse(service.isAfbreking(java.net.ConnectException("refused")))
    }

    // --- de bedrading van de opstartcontrole ---

    /**
     * Zonder observer maakt ArC deze bean pas bij het eerste request aan, en dan komt een
     * ongeldige timeout-combinatie pas aan het licht als een gebruiker een ophaalronde start.
     * De validatie zelf is elders gedekt; deze test bewaakt dat hij ook echt aan het opstarten
     * hangt en niet pas bij het eerste request draait.
     */
    @Test
    fun `de timeout-controle hangt aan het opstarten`() {
        val observer = BerichtensessiecacheService::class.java.methods.singleOrNull { methode ->
            methode.parameterTypes.contentEquals(arrayOf(io.quarkus.runtime.StartupEvent::class.java)) &&
                methode.parameterAnnotations.any { annotaties ->
                    annotaties.any { it.annotationClass == jakarta.enterprise.event.Observes::class }
                }
        }

        assertNotNull(observer, "geen @Observes StartupEvent-methode: de validatie draait dan pas bij het eerste request")
    }

    private companion object {
        const val READ_TIMEOUT_MS = 1000L

        const val HALF_ANTWOORD = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500\r\n\r\n{"
    }
}
