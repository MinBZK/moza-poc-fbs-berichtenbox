package nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten

import com.fasterxml.jackson.databind.ObjectMapper
import io.mockk.every
import io.mockk.mockk
import io.quarkus.redis.datasource.ReactiveRedisDataSource
import io.quarkus.redis.datasource.value.SetArgs
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.smallrye.mutiny.Uni
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.TestSessieConfig
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.time.Instant
import java.util.UUID

private val WACHTTIJD = Duration.ofSeconds(10)
private val ONTVANGER = Oin("00000000000000015001")
private val BEZIG = AggregationStatus(status = OphalenStatus.BEZIG, totaalMagazijnen = 1)

/** Redis bewaart niets op schijf: na een herstart zijn de berichten én de zoekindex weg. */
@QuarkusTest
@TestProfile(RealRedisTestProfile::class)
class ZoekindexHerstelTest {

    @Inject
    internal lateinit var berichtenCache: BerichtenCache

    @Inject
    lateinit var redis: ReactiveRedisDataSource

    @Test
    fun `na een herstart van Redis werken zoeken en filteren weer vanaf de eerste ophaalronde`() {
        leegRedis()

        assertTrue(startRonde(ONTVANGER))
        berichtenCache.store(BerichtenCache.cacheKey(ONTVANGER), listOf(bericht("werk"), bericht("prive"))).await().atMost(WACHTTIJD)

        val gezocht = berichtenCache.search(ONTVANGER, "belastingaangifte", 0, 20, null, null).await().atMost(WACHTTIJD)
        val gefilterd = berichtenCache.getPage(BerichtenCache.cacheKey(ONTVANGER), 0, 20, null, ONTVANGER, "werk").await().atMost(WACHTTIJD)

        assertEquals(2, gezocht.totalElements)
        assertEquals(1, gefilterd?.totalElements)
    }

    @Test
    fun `ophaalrondes die tegelijk een ontbrekende index zien, starten allemaal`() {
        leegRedis()

        val ontvangers = (2..9).map { Oin("0000000000000001500$it") }
        val gestart = Uni.join().all(ontvangers.map { ronde(it) }).andFailFast().await().atMost(WACHTTIJD)

        assertEquals(List(ontvangers.size) { true }, gestart)
        assertEquals(1, redis.search().ft_list().await().atMost(WACHTTIJD).count { it == BerichtenCache.SEARCH_INDEX })
    }

    // Andere testklassen op dezelfde Redis schrijven zonder ophaalronde en rekenen op de index.
    @AfterEach
    fun zetIndexTerug() {
        startRonde(Oin("00000000000000015010"))
    }

    private fun leegRedis() {
        // De cache maakt de index bij zijn eigen start, en die is pas bij het eerste gebruik. Zonder
        // deze aanroep valt die start na het legen, en slaagt de test ook zonder herstel.
        berichtenCache.getAggregationStatus("start").await().atMost(WACHTTIJD)
        redis.execute("FLUSHALL").await().atMost(WACHTTIJD)

        assertTrue(redis.search().ft_list().await().atMost(WACHTTIJD).isEmpty(), "de index hoort met de gegevens te verdwijnen")
    }

    private fun startRonde(ontvanger: Oin): Boolean = ronde(ontvanger).await().atMost(WACHTTIJD)

    private fun ronde(ontvanger: Oin): Uni<Boolean> =
        berichtenCache.trySetAggregationStatus(BerichtenCache.cacheKey(ontvanger), BEZIG, UUID.randomUUID().toString())

    private fun bericht(map: String) = Bericht(
        berichtId = UUID.randomUUID(),
        afzender = "00000001234567890000",
        afzenderNaam = "Belastingdienst",
        ontvanger = ONTVANGER,
        onderwerp = "Bericht over belastingaangifte",
        publicatietijdstip = Instant.parse("2026-03-10T10:00:00Z"),
        magazijnId = "00000001234567890000",
        aantalBijlagen = 0,
        map = map,
    )
}

class ZoekindexHerstelFoutpadenTest {

    private val redis = mockk<ReactiveRedisDataSource>()

    private val cache = RedisBerichtenCache(
        redis = redis,
        objectMapper = ObjectMapper(),
        sessieConfig = TestSessieConfig(),
        aggregationLockTtl = Duration.ofMinutes(2),
        startupRedisearchTimeoutSeconds = 5,
        redisBatchgrootte = 256,
        maxWaitingHandlers = 2048,
    )

    // Zonder index werkt de gewone lijst nog; de ronde weigeren zou de hele berichtenbox stilleggen.
    @ParameterizedTest
    @ValueSource(strings = ["opvragen faalt", "opvragen gooit", "opvragen hangt", "aanmaken faalt"])
    fun `een mislukt herstel van de index houdt de ophaalronde niet tegen`(storing: String) {
        val fout = IllegalStateException("RediSearch weigert")

        when (storing) {
            "opvragen faalt" -> every { redis.search().ft_list() } returns Uni.createFrom().failure(fout)
            "opvragen hangt" -> every { redis.search().ft_list() } returns Uni.createFrom().nothing()
            "opvragen gooit" -> every { redis.search() } throws fout
            "aanmaken faalt" -> {
                every { redis.search().ft_list() } returns Uni.createFrom().item(emptyList())
                every { redis.search().ftCreate(any(), any()) } returns Uni.createFrom().failure(fout)
            }
        }

        assertTrue("niet hersteld" in logVanRonde())
    }

    @Test
    fun `een index die een andere pod net eerder aanmaakte, is geen mislukt herstel`() {
        every { redis.search().ft_list() } returnsMany listOf(
            Uni.createFrom().item(emptyList()),
            Uni.createFrom().item(listOf(BerichtenCache.SEARCH_INDEX)),
        )
        every { redis.search().ftCreate(any(), any()) } returns Uni.createFrom().failure(IllegalStateException("Index already exists"))

        val log = logVanRonde()

        assertTrue("ontbreekt" in log)
        assertFalse("niet hersteld" in log)
    }

    private fun logVanRonde(): String = Logvanger().use { vanger ->
        // `false`: een andere ronde heeft de lock al. Genoeg om te zien dat de lock geprobeerd is.
        every { redis.value(String::class.java).setAndChanged(any(), any(), any<SetArgs>()) } returns Uni.createFrom().item(false)

        assertEquals(false, cache.trySetAggregationStatus("sleutel", BEZIG, "ronde").await().atMost(WACHTTIJD))

        vanger.tekst()
    }
}
