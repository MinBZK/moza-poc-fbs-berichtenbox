package nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import io.mockk.every
import io.mockk.mockk
import io.quarkus.redis.datasource.ReactiveRedisDataSource
import io.quarkus.redis.datasource.search.Document
import io.quarkus.redis.datasource.search.QueryArgs
import io.quarkus.redis.datasource.search.SearchQueryResponse
import io.quarkus.redis.datasource.transactions.ReactiveTransactionalRedisDataSource
import io.quarkus.redis.datasource.value.ReactiveValueCommands
import io.quarkus.redis.datasource.value.SetArgs
import io.smallrye.mutiny.Uni
import io.vertx.core.impl.NoStackTraceThrowable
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
import java.time.Instant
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
        objectMapper = ObjectMapper().registerModule(JavaTimeModule()),
        sessieConfig = TestSessieConfig(),
        aggregationLockTtl = Duration.ofMinutes(2),
        startupRedisearchTimeoutSeconds = 5,
        redisBatchgrootte = 256,
        maxWaitingHandlers = 2048,
    )

    private val ontvanger = Bsn("999993653")

    @ParameterizedTest
    @ValueSource(
        strings = [
            "getPage", "getPageFiltered", "search", "getById", "update", "delete", "store", "createBericht",
            "storeAggregationStatus", "updateAggregationStatus", "trySetAggregationStatus", "getAggregationStatus",
        ],
    )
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
                    "delete" -> cache.delete(sleutel, ontvanger)
                    "store" -> cache.store(key, listOf(bericht(sleutel)))
                    "createBericht" -> cache.createBericht(bericht(sleutel), ontvanger)
                    "storeAggregationStatus" -> cache.storeAggregationStatus(key, AggregationStatus())
                    "updateAggregationStatus" -> cache.updateAggregationStatus(key, AggregationStatus(), "ronde")
                    "trySetAggregationStatus" -> cache.trySetAggregationStatus(key, AggregationStatus(), "ronde")
                    else -> cache.getAggregationStatus(key)
                }.await().indefinitely()
            }

            vanger.tekst()
        }

        assertTrue("mislukt" in log, log)
        assertTrue(IllegalStateException::class.java.name in log, log)
        assertGeenOntvanger(log)
    }

    @Test
    fun `een mislukte tombstone-lookup meldt onbekend, zonder de melding van Redis in de log`() {
        stubFalendeRedis(IllegalStateException("ERR bij ${ontvanger.waarde}"))

        val log = Logvanger().use { vanger ->
            val verwijderd = cache.isVerwijderdVoor(BerichtSleutel("00000001800866472000", UUID.randomUUID()), ontvanger)

            assertFalse(verwijderd.await().indefinitely())

            vanger.tekst()
        }

        assertTrue("Tombstone-lookup mislukt" in log, log)
        assertTrue(IllegalStateException::class.java.name in log, log)
        assertGeenOntvanger(log)
    }

    @ParameterizedTest
    @CsvSource(
        "NOAUTH Authentication required., (Redis=NOAUTH)",
        "OOM command not allowed when used memory > 'maxmemory'., (Redis=OOM)",
        "ERR unknown command 'FT.SEARCH' with args beginning with: '999993653', (Redis=unknown command)",
        "ERR iets anders met 999993653, (Redis=ERR)",
        "ERR invalid password, (Redis=invalid password)",
        "ERR max number of clients reached, (Redis=max number of clients reached)",
        "CONNECTION_CLOSED, (Redis=CONNECTION_CLOSED)",
        "Index already exists, (Redis=index already exists)",
        "Property `ontvanger` not loaded nor in schema, (Redis=not loaded nor in schema)",
        "berichten-idx: no such index, (Redis=no such index)",
    )
    fun `de vaste code van Redis blijft in de log`(melding: String, verwacht: String) {
        val log = logVanZoekfout(melding)

        assertTrue("${ErrorType::class.java.name} $verwacht" in log, log)
        assertGeenOntvanger(log)
    }

    // Vert.x geeft deze zonder eigen type en zonder stack.
    @ParameterizedTest
    @CsvSource(
        "Redis waiting queue is full, NoStackTraceThrowable (Redis waiting queue is full)",
        "Connection is closed, NoStackTraceThrowable (Connection is closed)",
        "iets met 999993653, NoStackTraceThrowable",
    )
    fun `een volle wachtrij en een gesloten connection blijven herkenbaar`(melding: String, verwacht: String) {
        val log = logVanZoekfout(NoStackTraceThrowable(melding))

        assertTrue(verwacht in log, log)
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

    private fun logVanZoekfout(melding: String): String = logVanZoekfout(ErrorType.create(melding))

    private fun logVanZoekfout(fout: Throwable): String {
        stubFalendeRedis(fout)

        return Logvanger().use { vanger ->
            assertThrows<Throwable> { cache.search(ontvanger, "aanslag", 0, 20).await().indefinitely() }

            vanger.tekst()
        }
    }

    private fun bericht(sleutel: BerichtSleutel) = Bericht(
        berichtId = sleutel.berichtId,
        afzender = sleutel.magazijnId,
        afzenderNaam = "Testmagazijn",
        ontvanger = ontvanger,
        onderwerp = "Aanslag",
        publicatietijdstip = Instant.parse("2026-01-01T00:00:00Z"),
        magazijnId = sleutel.magazijnId,
        aantalBijlagen = 0,
    )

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

        val waarden = mockk<ReactiveValueCommands<String, String>> {
            every { set(any(), any(), any<SetArgs>()) } returns Uni.createFrom().failure(fout)
            every { setAndChanged(any(), any(), any<SetArgs>()) } returns Uni.createFrom().failure(fout)
        }

        // Buiten het blok: daarbinnen is `get` die van MockK zelf.
        every { waarden.get(any()) } returns Uni.createFrom().failure(fout)
        every { redis.value(String::class.java) } returns waarden

        every { redis.key() } returns mockk {
            every { exists(any<String>()) } returns Uni.createFrom().failure(fout)
        }

        every { redis.execute(any<String>(), *anyVararg<String>()) } returns Uni.createFrom().failure(fout)
        every { redis.withTransaction(any<Function<ReactiveTransactionalRedisDataSource, Uni<Void>>>()) } returns Uni.createFrom().failure(fout)

        every {
            redis.withTransaction(
                any<Function<ReactiveRedisDataSource, Uni<Any>>>(),
                any<BiFunction<Any, ReactiveTransactionalRedisDataSource, Uni<Void>>>(),
                *anyVararg(),
            )
        } returns Uni.createFrom().failure(fout)
    }
}
