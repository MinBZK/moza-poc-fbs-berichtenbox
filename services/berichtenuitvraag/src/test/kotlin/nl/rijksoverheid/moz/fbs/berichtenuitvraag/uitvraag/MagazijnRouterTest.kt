package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import io.quarkus.runtime.Startup
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import jakarta.ws.rs.WebApplicationException
import java.util.UUID
import nl.rijksoverheid.moz.fbs.common.exception.isKapotAntwoord
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijninschrijving
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import nl.rijksoverheid.moz.fbs.testhulp.AfbrekendeServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI
import java.time.Duration

// @QuarkusTest zodat de rest-client-runtime aanwezig is; `QuarkusRestClientBuilder.build`
// heeft die nodig om een client-proxy op te bouwen. Mock-profiel: zonder profiel zou
// de (inactieve) Redis-client de boot laten falen nu de testsuite geen
// quarkus.redis.hosts meer zet (dat zou Dev Services voor de keten-E2E onderdrukken).
//
// De register-validatie zelf (OIN-keys, URL/TLS, leeg register) heeft eigen tests
// in fbs-magazijnregister; hier pinnen we alleen het routeringsgedrag.
@QuarkusTest
@TestProfile(MockSessiecacheProfile::class)
class MagazijnRouterTest {

    private val oinA = WireMockBackendsResource.OIN_A
    private val onbekendeOin = "99999999999999999999"

    private fun routerMet(vararg inschrijvingen: Pair<String, String>, readTimeout: Duration = Duration.ofSeconds(10)): MagazijnRouter =
        MagazijnRouter(
            register = object : Magazijnregister {
                private val entries = inschrijvingen.map { (oin, url) ->
                    Magazijninschrijving(Oin(oin), URI.create(url), naam = "Magazijn A")
                }

                override fun alle(): Collection<Magazijninschrijving> = entries
                override fun voorOin(oin: Oin): Magazijninschrijving? = entries.firstOrNull { it.oin == oin }
            },
            config = object : MagazijnRouterConfig {
                override fun connectTimeout(): Duration = Duration.ofSeconds(2)
                override fun readTimeout(): Duration = readTimeout
            },
            tlsRegistry = testTlsRegistry(),
            bijlageConfig = object : BijlageConfig {
                override fun maxStilstand(): Duration = Duration.ofSeconds(60)
                override fun maxStreams(): Int = 20
                override fun maxStreamsPerOntvanger(): Int = 3
            },
        )

    @Test
    fun `forMagazijn bouwt een client voor een bekende magazijnId`() {
        val router = routerMet(oinA to "http://localhost:8081")

        assertNotNull(router.forMagazijn(oinA))
    }

    @Test
    fun `forMagazijn hergebruikt dezelfde client-instance per magazijnId`() {
        val router = routerMet(oinA to "http://localhost:8081")

        val eerste = router.forMagazijn(oinA)
        val tweede = router.forMagazijn(oinA)

        assertSame(eerste, tweede)
    }

    /** De read-timeout stopt zodra de headers binnen zijn; daarna is er alleen de grens op stilstand. */
    @Test
    fun `een magazijn dat na de headers stilvalt houdt openen, bijwerken en verwijderen niet vast`() {
        val half = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500\r\n\r\n{"
        val id = UUID.randomUUID()

        AfbrekendeServer(half, valtStil = true).use { server ->
            val client = routerMet(oinA to "${server.url}", readTimeout = Duration.ofSeconds(1)).forMagazijn(oinA)

            mapOf(
                "openen" to { client.bericht("BSN:999993653", id) },
                "bijwerken" to { client.patchBericht("BSN:999993653", id, UitvraagDtoMapper.MagazijnPatch(null, "map")) },
                "verwijderen" to { client.verwijderBericht("BSN:999993653", id) },
            ).forEach { (naam, aanroep) ->
                val start = System.nanoTime()

                val fout = assertTimeoutPreemptively<RuntimeException>(Duration.ofSeconds(15), {
                    assertThrows(RuntimeException::class.java) { aanroep() }
                }, naam)

                val duur = Duration.ofNanos(System.nanoTime() - start).toMillis()
                assertTrue(isKapotAntwoord(fout), "$naam: $fout")
                assertTrue(duur >= 1500, "$naam brak af na $duur ms, te dicht op de read-timeout")
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["PT0S", "PT-1S", "P30D"])
    fun `een read-timeout zonder bruikbare grens houdt de start tegen`(readTimeout: Duration) {
        val fout = assertThrows(IllegalArgumentException::class.java) { routerMet(readTimeout = readTimeout) }

        assertTrue("magazijn-router.read-timeout" in fout.message!!, fout.message)
        assertTrue(MagazijnRouter::class.java.isAnnotationPresent(Startup::class.java), "anders faalt pas het eerste verzoek")
    }

    @Test
    fun `voorBijlagen geeft een eigen client, en hergebruikt die per magazijnId`() {
        val router = routerMet(oinA to "http://localhost:8081")

        val bijlagen = router.voorBijlagen(oinA)

        assertNotSame(router.forMagazijn(oinA), bijlagen, "een eigen client, dus een eigen connection pool")
        assertSame(bijlagen, router.voorBijlagen(oinA))
    }

    @Test
    fun `voorBijlagen gooit 502 bij een onbekende magazijnId`() {
        val router = routerMet(oinA to "http://localhost:8081")

        val fout = assertThrows(WebApplicationException::class.java) { router.voorBijlagen(onbekendeOin) }

        assertEquals(502, fout.response.status)
    }

    @Test
    fun `forMagazijn gooit 502 bij een onbekende magazijnId`() {
        val router = routerMet(oinA to "http://localhost:8081")

        val ex = assertThrows(WebApplicationException::class.java) {
            router.forMagazijn(onbekendeOin)
        }

        assertEquals(502, ex.response.status)
    }

    @Test
    fun `forMagazijn gooit 502 bij een niet-OIN-vormige magazijnId`() {
        // Een magazijnId die geen geldige OIN is kan nooit in het register staan;
        // zelfde topologie-mismatch-classificatie als een onbekende OIN.
        val router = routerMet(oinA to "http://localhost:8081")

        val ex = assertThrows(WebApplicationException::class.java) {
            router.forMagazijn("magazijn-a")
        }

        assertEquals(502, ex.response.status)
    }

    // NB: de catch-tak in forMagazijn (QuarkusRestClientBuilder.build() faalt → 502) is
    // defense-in-depth en bewust niet los getest: `build()` is lui en gooit niet op een
    // syntactisch geldige-maar-kromme URL. Zo'n URL surfacet pas bij de echte HTTP-call als
    // ProcessingException → 502 via mapUpstreamFout (gedekt in de service-faulttests). De
    // tak vangt enkel een RestClientDefinitionException die een config-URL niet kan uitlokken.
}
