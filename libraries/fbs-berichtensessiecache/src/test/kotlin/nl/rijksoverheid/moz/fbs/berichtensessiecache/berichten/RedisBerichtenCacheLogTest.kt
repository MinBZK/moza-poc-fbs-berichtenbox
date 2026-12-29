package nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten

import com.fasterxml.jackson.databind.ObjectMapper
import io.mockk.every
import io.mockk.mockk
import io.quarkus.redis.datasource.ReactiveRedisDataSource
import io.quarkus.redis.datasource.search.Document
import io.quarkus.redis.datasource.search.QueryArgs
import io.quarkus.redis.datasource.search.SearchQueryResponse
import io.quarkus.redis.datasource.transactions.ReactiveTransactionalRedisDataSource
import io.smallrye.mutiny.Uni
import io.vertx.redis.client.impl.types.ErrorType
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.TestSessieConfig
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.util.UUID
import java.util.function.BiFunction
import java.util.function.Function

/**
 * Redis noemt de zoekvraag of de argumenten in zijn foutmelding (`unknown command 'FT.SEARCH', with
 * args beginning with: ...`), en daarin staat de ontvanger. De log krijgt het type van de fout en de
 * vaste code van Redis, zodat een verkeerd wachtwoord nog te onderscheiden is van een vol geheugen.
 */
class RedisBerichtenCacheLogTest {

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

    private val ontvanger = Bsn("999993653")

    @ParameterizedTest
    @ValueSource(strings = ["getPage", "getPageFiltered", "search", "getById", "update", "delete"])
    fun `een fout uit Redis komt zonder zijn melding in de log`(bewerking: String) {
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
        assertGeenOntvanger(log)
    }

    @ParameterizedTest
    @CsvSource(
        "NOAUTH Authentication required., (Redis=NOAUTH)",
        "OOM command not allowed when used memory > 'maxmemory'., (Redis=OOM)",
        "ERR unknown command 'FT.SEARCH' with args beginning with: '999993653', (Redis=ERR)",
        "berichten-idx: no such index, (Redis=no such index)",
    )
    fun `de vaste code van Redis blijft in de log`(melding: String, verwacht: String) {
        val log = logVanZoekfout(melding)

        assertTrue("${ErrorType::class.java.name} $verwacht" in log, log)
        assertGeenOntvanger(log)
    }

    @ParameterizedTest
    @ValueSource(strings = ["999993653 is geen veld", "Syntax error at offset 14 near 999993653", ""])
    fun `een melding zonder bekende code laat alleen het type achter`(melding: String) {
        val log = logVanZoekfout(melding)

        assertTrue(ErrorType::class.java.name in log, log)
        assertFalse("Redis=" in log, log)
        assertGeenOntvanger(log)
    }

    @Test
    fun `een corrupt zoekdocument komt zonder zijn waarde in de log`() {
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
        assertTrue(CacheCorruptedException::class.java.name in log, log)
        assertGeenOntvanger(log)
    }

    private fun logVanZoekfout(melding: String): String {
        stubFalendeRedis(ErrorType.create(melding))

        return Logvanger().use { vanger ->
            assertThrows<Throwable> { cache.search(ontvanger, "aanslag", 0, 20).await().indefinitely() }

            vanger.tekst()
        }
    }

    private fun assertGeenOntvanger(log: String) =
        herkenbareDelen(ontvanger.waarde).forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }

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
