package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.quarkus.redis.datasource.ReactiveRedisDataSource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.KorteSessieRedisTestProfile
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.RedisSessieRegister
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.SessieRegister
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

/** De meting tegen een echte Redis: de sessietelling uit de verloopindex en het geheugen uit `INFO`. */
@QuarkusTest
@TestProfile(KorteSessieRedisTestProfile::class)
class OpslagMeterRedisTest {

    @Inject
    lateinit var sessiecache: Sessiecache

    @Inject
    lateinit var redis: ReactiveRedisDataSource

    @Inject
    internal lateinit var register: SessieRegister

    @Inject
    internal lateinit var meter: OpslagMeter

    private val registry = SimpleMeterRegistry()

    @BeforeEach
    fun koppel() {
        Metrics.addRegistry(registry)
        // De container wordt gedeeld: sessies uit een eerdere test tellen anders mee.
        redis.key().del(RedisSessieRegister.VERLOOP_INDEX).await().atMost(WACHTTIJD)
    }

    @AfterEach
    fun ontkoppel() {
        redis.execute("CONFIG", "SET", "maxmemory", "0").await().atMost(WACHTTIJD)
        Metrics.removeRegistry(registry)
    }

    @Test
    fun `telt ontvangers met een lopende sessie, en niet wie uitlogde, verliep of op opruimen wacht`() {
        assertEquals(0L, geteld(), "zonder index")

        val eerste = sessiecache.startSessie(A)
        sessiecache.startSessie(B)
        assertEquals(2L, geteld())

        sessiecache.startSessie(B)
        assertEquals(2L, geteld(), "een tweede sessie van dezelfde ontvanger")

        register.markeerVoorVeeg(C).await().atMost(WACHTTIJD)
        assertEquals(2L, geteld(), "een wachtende opruiming")

        sessiecache.beeindigSessie(eerste.sessieId, A)
        assertEquals(1L, geteld(), "na uitloggen")

        // Inactiviteit van 4 s in dit profiel.
        Thread.sleep(4200)
        assertEquals(0L, geteld(), "na verlopen")
    }

    @Test
    fun `leest het geheugen en het ingestelde maximum`() {
        redis.execute("CONFIG", "SET", "maxmemory", "0").await().atMost(WACHTTIJD)
        meter.meet().await().atMost(WACHTTIJD)

        assertEquals(1.0, waarde("fbs.opslag.bereikbaar"))
        assertTrue(waarde("fbs.opslag.geheugen") > 0, "geheugen: ${waarde("fbs.opslag.geheugen")}")
        assertTrue(waarde("fbs.opslag.geheugen.maximum").isNaN())

        redis.execute("CONFIG", "SET", "maxmemory", "500mb").await().atMost(WACHTTIJD)
        meter.meet().await().atMost(WACHTTIJD)

        assertEquals(500.0 * 1024 * 1024, waarde("fbs.opslag.geheugen.maximum"))
    }

    // Hierop steunt de melding dat de opslag bijna vol is: bereikbaar zegt hier niets, en een lopende
    // sessie is niet meer te gebruiken.
    @Test
    fun `een volle opslag blijft bereikbaar, maar weigert elk verzoek van wie is ingelogd`() {
        val sessie = sessiecache.startSessie(D)
        redis.execute("CONFIG", "SET", "maxmemory", "1mb").await().atMost(WACHTTIJD)

        assertThrows<SessiecacheException.Onbereikbaar> { sessiecache.raakSessie(sessie.sessieId, D) }

        meter.meet().await().atMost(WACHTTIJD)
        assertEquals(1.0, waarde("fbs.opslag.bereikbaar"))
        assertTrue(waarde("fbs.opslag.geheugen") > waarde("fbs.opslag.geheugen.maximum"))
    }

    private fun geteld(): Long = register.aantalOntvangersMetSessie().await().atMost(WACHTTIJD)

    private fun waarde(naam: String): Double = registry.get(naam).gauge().value()

    private companion object {
        val WACHTTIJD: Duration = Duration.ofSeconds(5)
        val A = Oin("00000000000000014821")
        val B = Oin("00000000000000014822")
        val C = Bsn("999990019")

        // Alleen voor de volle opslag: die sessie blijft staan, en telt anders mee bij de sessietelling.
        val D = Oin("00000000000000014824")
    }
}
