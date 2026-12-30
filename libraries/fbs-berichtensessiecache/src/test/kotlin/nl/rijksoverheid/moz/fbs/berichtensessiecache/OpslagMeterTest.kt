package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.quarkus.redis.datasource.ReactiveRedisDataSource
import io.quarkus.runtime.StartupEvent
import io.smallrye.mutiny.Uni
import io.vertx.mutiny.redis.client.Response
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.SessieRegister
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/** Zonder Redis: wat er gebeurt als de opslag niet of onbruikbaar antwoordt. Een echte staat in [OpslagMeterRedisTest]. */
class OpslagMeterTest {

    private val registry = SimpleMeterRegistry()
    private val redis = mockk<ReactiveRedisDataSource>()
    private val sessies = mockk<SessieRegister>()
    private val meter = OpslagMeter(redis, sessies, Duration.ofMillis(100))

    @BeforeEach
    fun koppel() {
        Metrics.addRegistry(registry)
        OpslagMeting.registreer()
        every { sessies.aantalOntvangersMetSessie() } returns Uni.createFrom().item(3L)
        info("used_memory:1000\r\nmaxmemory:4000\r\n")
    }

    @AfterEach
    fun ontkoppel() {
        meter.stop()
        Metrics.removeRegistry(registry)
    }

    @Test
    fun `vóór de eerste meting is alles onbekend en niet 0`() {
        assertEquals(listOf(Double.NaN, Double.NaN, Double.NaN, Double.NaN), stand())
    }

    @Test
    fun `een gelukte meting levert elke waarde`() {
        meet()

        assertEquals(listOf(1.0, 1000.0, 4000.0, 3.0), stand())
    }

    @Test
    fun `zonder maxmemory is het maximum onbekend en niet 0`() {
        info("# Memory\r\nused_memory:1000\r\nmaxmemory:0\r\n")

        meet()

        assertEquals(listOf(1.0, 1000.0, Double.NaN, 3.0), stand())
    }

    @ParameterizedTest
    @ValueSource(strings = ["geweigerd", "onbruikbaar", "leeg"])
    fun `een geweigerde of onbruikbare geheugenvraag maakt alleen het geheugen onbekend`(antwoord: String) {
        when (antwoord) {
            "geweigerd" -> every { redis.execute("INFO", "memory") } returns Uni.createFrom().failure(IllegalStateException("NOPERM"))
            "onbruikbaar" -> info("maxmemory:4000")
            "leeg" -> info("")
        }

        meet()

        assertEquals(listOf(1.0, Double.NaN, Double.NaN, 3.0), stand())
    }

    @ParameterizedTest
    @ValueSource(strings = ["faalt", "gooit", "zwijgt", "info zwijgt"])
    fun `een mislukte meting telt als onbereikbaar, wist de oude waarden en herstelt`(storing: String) {
        meet()

        when (storing) {
            "faalt" -> every { sessies.aantalOntvangersMetSessie() } returns Uni.createFrom().failure(IllegalStateException("weg"))
            "gooit" -> every { sessies.aantalOntvangersMetSessie() } throws IllegalStateException("weg")
            "zwijgt" -> every { sessies.aantalOntvangersMetSessie() } returns Uni.createFrom().nothing()
            "info zwijgt" -> every { redis.execute("INFO", "memory") } returns Uni.createFrom().nothing()
        }

        repeat(2) { meet() }

        assertEquals(listOf(0.0, Double.NaN, Double.NaN, Double.NaN), stand())

        every { sessies.aantalOntvangersMetSessie() } returns Uni.createFrom().item(0L)
        info("used_memory:2000\r\nmaxmemory:4000\r\n")
        meet()

        assertEquals(listOf(1.0, 2000.0, 4000.0, 0.0), stand())
    }

    @Test
    fun `de metingen lopen door na een mislukte, en stoppen met de dienst`() {
        val keren = AtomicInteger()

        every { sessies.aantalOntvangersMetSessie() } answers {
            if (keren.incrementAndGet() == 1) throw IllegalStateException("weg") else Uni.createFrom().item(7L)
        }

        meter.start(StartupEvent())
        val einde = System.nanoTime() + Duration.ofSeconds(5).toNanos()

        while (stand().last() != 7.0) {
            check(System.nanoTime() < einde) { "geen meting na een mislukte" }
            Thread.sleep(20)
        }

        meter.stop()
        Thread.sleep(150)
        val na = keren.get()
        Thread.sleep(350)

        assertEquals(na, keren.get())
    }

    @ParameterizedTest
    @ValueSource(strings = ["PT0S", "-PT1S"])
    fun `een interval van nul of minder weigert de start`(interval: String) {
        assertThrows<IllegalArgumentException> { OpslagMeter(redis, sessies, Duration.parse(interval)) }
    }

    private fun meet() {
        meter.meet().await().atMost(Duration.ofSeconds(5))
    }

    private fun info(tekst: String) {
        val antwoord = mockk<Response>()
        every { antwoord.toString() } returns tekst
        every { redis.execute("INFO", "memory") } returns Uni.createFrom().item(antwoord)
    }

    private fun stand() = listOf("fbs.opslag.bereikbaar", "fbs.opslag.geheugen", "fbs.opslag.geheugen.maximum", "fbs.ontvangers.met.sessie")
        .map { registry.get(it).gauge().value() }
}
