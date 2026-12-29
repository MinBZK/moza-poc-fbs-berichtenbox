package nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten

import com.fasterxml.jackson.databind.ObjectMapper
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.redis.datasource.ReactiveRedisDataSource
import io.quarkus.redis.datasource.hash.ReactiveHashCommands
import io.quarkus.redis.datasource.search.Document
import io.quarkus.redis.datasource.search.QueryArgs
import io.quarkus.redis.datasource.search.SearchQueryResponse
import io.quarkus.redis.datasource.transactions.ReactiveTransactionalRedisDataSource
import io.smallrye.mutiny.Uni
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.TestSessieConfig
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.util.UUID
import java.util.function.BiFunction
import java.util.function.Function

/**
 * Lezen raakt alleen wat het leest. Vroeger verlengde elke read de TTL van de gegevens; nu is die
 * TTL een vast vangnet ná de laatste sessie, en een read die toch nog een transactie of
 * TTL-commando stuurt, zou dat vangnet weer laten meeschuiven. De mock zonder `relaxed` laat elke
 * onverwachte aanroep falen.
 */
class RedisBerichtenCacheLezenTest {

    private val redis = mockk<ReactiveRedisDataSource>(relaxed = false)

    private val cache = RedisBerichtenCache(
        redis = redis,
        objectMapper = ObjectMapper(),
        sessieConfig = TestSessieConfig(),
        aggregationLockTtl = Duration.ofMinutes(2),
        startupRedisearchTimeoutSeconds = 5,
        redisBatchgrootte = 256,
        maxWaitingHandlers = 2048,
    )

    @Test
    fun `getById leest alleen de hash en stuurt geen TTL-commando`() {
        val berichtId = UUID.randomUUID()
        val ontvanger = Oin("00000001234567890000")
        val berichtKey = BerichtenCache.berichtKey(BerichtSleutel("00000001800866472000", berichtId))

        val hashCommands = mockk<ReactiveHashCommands<String, String, String>>()
        every { redis.hash(String::class.java) } returns hashCommands
        every { hashCommands.hgetall(berichtKey) } returns Uni.createFrom().item(
            mapOf(
                "berichtId" to berichtId.toString(),
                "afzender" to "00000001800866472000",
                "afzenderNaam" to "Testmagazijn",
                "ontvanger" to ontvanger.waarde,
                "ontvangerType" to "OIN",
                "onderwerp" to "onderwerp",
                "publicatietijdstip" to "2026-01-01T00:00:00Z",
                "magazijnId" to "00000001800866472000",
                "aantalBijlagen" to "0",
            ),
        )

        val bericht = cache.getById(BerichtSleutel("00000001800866472000", berichtId), ontvanger).await().indefinitely()

        assertNotNull(bericht)
        assertEquals(berichtId, bericht!!.berichtId)
        verify(exactly = 0) { redis.key() }
        verify(exactly = 0) { redis.withTransaction(any()) }
    }

    /**
     * Redis noemt de zoekvraag of de argumenten in zijn foutmelding (`unknown command 'FT.SEARCH', with
     * args beginning with: ...`), en Jackson het stuk JSON dat niet paste.
     */
    @ParameterizedTest
    @ValueSource(strings = ["getPage", "getPageFiltered", "search", "getById", "update", "delete"])
    fun `een fout uit Redis komt zonder zijn melding in de log`(bewerking: String) {
        val ontvanger = Bsn("999993653")
        val sleutel = BerichtSleutel("00000001800866472000", UUID.randomUUID())
        val key = BerichtenCache.cacheKey(ontvanger)

        stubFalendeRedis(IllegalStateException("ERR bij @ontvanger:{${ontvanger.waarde}}"))

        val log = Logvanger().use { vanger ->
            assertThrows<IllegalStateException> {
                when (bewerking) {
                    "getPage" -> cache.getPage(key, 0, 20)
                    "getPageFiltered" -> cache.getPage(key, 0, 20, afzender = sleutel.magazijnId, ontvanger = ontvanger)
                    "search" -> cache.search(ontvanger, "aanslag", 0, 20)
                    "getById" -> cache.getById(sleutel, ontvanger)
                    "update" -> cache.updateBerichtMetadata(sleutel, ontvanger, "gelezen", null)
                    else -> cache.delete(sleutel, ontvanger)
                }.await().indefinitely()
            }

            vanger.tekst()
        }

        assertTrue("mislukt" in log, log)
        assertTrue(IllegalStateException::class.java.name in log, log)
        herkenbareDelen(ontvanger.waarde).forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
    }

    @Test
    fun `een corrupt zoekdocument komt zonder zijn waarde in de log`() {
        val ontvanger = Bsn("999993653")
        val document = mockk<Document> {
            every { property("berichtId") } returns mockk { every { asString() } returns "bericht van 999993653" }
        }

        every { redis.search() } returns mockk {
            every { ftSearch(any<String>(), any<String>(), any<QueryArgs>()) } returns
                Uni.createFrom().item(mockk<SearchQueryResponse> { every { documents() } returns listOf(document) })
        }

        val log = Logvanger().use { vanger ->
            assertThrows<CacheCorruptedException> { cache.search(ontvanger, "aanslag", 0, 20).await().indefinitely() }
            vanger.tekst()
        }

        assertTrue("Cache-document corrupt" in log, log)
        herkenbareDelen(ontvanger.waarde).forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
    }

    private fun stubFalendeRedis(fout: Throwable) {
        every { redis.list(String::class.java) } returns mockk {
            every { lrange(any(), any(), any()) } returns Uni.createFrom().failure(fout)
            every { llen(any()) } returns Uni.createFrom().item(1L)
        }
        every { redis.search() } returns mockk {
            every { ftSearch(any<String>(), any<String>(), any<QueryArgs>()) } returns Uni.createFrom().failure(fout)
        }
        every { redis.hash(String::class.java) } returns mockk {
            every { hgetall(any()) } returns Uni.createFrom().failure(fout)
        }
        every {
            redis.withTransaction(
                any<Function<ReactiveRedisDataSource, Uni<Any>>>(),
                any<BiFunction<Any, ReactiveTransactionalRedisDataSource, Uni<Void>>>(),
                *anyVararg(),
            )
        } returns Uni.createFrom().failure(fout)
    }
}
