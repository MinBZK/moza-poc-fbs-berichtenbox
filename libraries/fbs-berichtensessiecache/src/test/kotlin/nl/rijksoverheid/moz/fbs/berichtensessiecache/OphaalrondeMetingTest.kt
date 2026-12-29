package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.smallrye.mutiny.Multi
import io.smallrye.mutiny.Uni
import io.smallrye.mutiny.helpers.test.AssertSubscriber
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.OphaalrondeMeting.Bevragingsuitkomst
import nl.rijksoverheid.moz.fbs.berichtensessiecache.OphaalrondeMeting.Grens
import nl.rijksoverheid.moz.fbs.berichtensessiecache.OphaalrondeMeting.Rondeuitkomst
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnBevragingGestart
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.MagazijnEvent
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.OphalenGereed
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.OphalenMisluktNaBevraging
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.OphalenMisluktVoorBevraging
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.Circuitstand
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnAggregatieBulkhead
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnFault
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnResult
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration

/** Elke test leest zijn eigen registry; de globale telt over testklassen heen door. */
class OphaalrondeMetingTest {

    private val registry = SimpleMeterRegistry()

    @BeforeEach
    fun koppel() {
        Metrics.addRegistry(registry)
    }

    @AfterEach
    fun ontkoppel() {
        Metrics.removeRegistry(registry)
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3])
    fun `na de start staat elke reeks van elk magazijn klaar op 0`(aantal: Int) {
        val magazijnen = (1..aantal).map { "start-$aantal-$it" }.toSet()

        OphaalrondeMeting.registreer(magazijnen) { Circuitstand.NORMAAL }

        assertEquals(Rondeuitkomst.entries.map { it.label }.toSet(), registry.find("fbs.ophaalronde").timers().map { it.id.getTag("uitkomst") }.toSet())

        for (magazijn in magazijnen) {
            val tellers = registry.find("fbs.magazijn.bevraging").tag("magazijn", magazijn).counters()

            assertEquals(Bevragingsuitkomst.entries.map { it.label }.toSet(), tellers.map { it.id.getTag("uitkomst") }.toSet())
            assertEquals(0.0, tellers.sumOf { it.count() })
            assertEquals(0L, registry.get("fbs.magazijn.bevraging.duur").tag("magazijn", magazijn).timer().count())
            assertEquals(0.0, circuit(magazijn))
        }
    }

    @Test
    fun `de circuitstand volgt per magazijn, en na een nieuwe start de nieuwe circuit breaker`() {
        val standen = mutableMapOf("circuit-a" to Circuitstand.NORMAAL, "circuit-b" to Circuitstand.OP_PROEF)
        OphaalrondeMeting.registreer(standen.keys) { standen.getValue(it) }

        assertEquals(listOf(0.0, 1.0), listOf(circuit("circuit-a"), circuit("circuit-b")))

        standen["circuit-a"] = Circuitstand.OVERGESLAGEN

        assertEquals(listOf(2.0, 1.0), listOf(circuit("circuit-a"), circuit("circuit-b")))

        OphaalrondeMeting.registreer(standen.keys) { Circuitstand.NORMAAL }

        assertEquals(listOf(0.0, 0.0), listOf(circuit("circuit-a"), circuit("circuit-b")))
    }

    @ParameterizedTest
    @MethodSource("slotevents")
    fun `een ronde telt één keer, met de uitkomst van het slotevent`(slot: MagazijnEvent?, uitkomst: String) {
        val events = listOfNotNull(MagazijnBevragingGestart("a", "A"), slot)

        val doorgegeven = OphaalrondeMeting.ronde { Multi.createFrom().iterable(events) }.collect().asList().await().indefinitely()

        assertEquals(events, doorgegeven)
        assertEquals(mapOf(uitkomst to 1L), rondes())
    }

    @Test
    fun `een ronde die in de stream of al bij de start faalt, telt als mislukt`() {
        assertThrows<IllegalStateException> {
            OphaalrondeMeting.ronde { Multi.createFrom().failure(IllegalStateException("stream")) }.collect().asList().await().indefinitely()
        }
        assertThrows<WebApplicationException> { OphaalrondeMeting.ronde { throw WebApplicationException("weg", 503) } }
        assertThrows<IllegalArgumentException> { OphaalrondeMeting.ronde { throw IllegalArgumentException("drift") } }

        assertEquals(mapOf("mislukt" to 3L), rondes())
    }

    @Test
    fun `een 409 omdat er al een ronde loopt, is geen ronde`() {
        assertThrows<WebApplicationException> { OphaalrondeMeting.ronde { throw WebApplicationException("loopt al", 409) } }

        assertEquals(emptyMap<String, Long>(), rondes())
    }

    @ParameterizedTest
    @EnumSource(MagazijnFault::class)
    internal fun `elke fout telt bij zijn eigen magazijn onder zijn soort`(fault: MagazijnFault) {
        val verwacht = when (fault) {
            MagazijnFault.TIMEOUT -> "timeout"
            MagazijnFault.HTTP_5XX, MagazijnFault.HTTP_4XX, MagazijnFault.HTTP_3XX, MagazijnFault.MALFORMED, MagazijnFault.OVERFLOW -> "foutantwoord"
            MagazijnFault.NETWORK -> "onbereikbaar"
            MagazijnFault.INTERNAL_BUG -> "interne_fout"
            MagazijnFault.CIRCUIT_OPEN -> "overgeslagen"
            MagazijnFault.OVERBELAST -> "geen_plek"
        }

        OphaalrondeMeting.bevraging(MagazijnResult.Failure("fout-a", "A", RuntimeException("x"), fault))
        OphaalrondeMeting.bevraging(MagazijnResult.Success("fout-b", "B", emptyList(), afgekapt = false, totaalBeschikbaar = 0))

        val geteld = registry.find("fbs.magazijn.bevraging").counters().filter { it.count() > 0 }
            .associate { it.id.getTag("magazijn") to it.id.getTag("uitkomst") }

        assertEquals(mapOf("fout-a" to verwacht, "fout-b" to "geslaagd"), geteld)
    }

    @Test
    fun `een ronde boven haar grens laat alleen het meerdere wachten, en de rij loopt leeg`() {
        OphaalrondeMeting.registreer(emptySet()) { Circuitstand.NORMAAL }
        val bulkhead = MagazijnAggregatieBulkhead(maxConcurrent = 2, maxParallelPerRonde = 2, maxWachttijdMs = 1000)
        val wachtendTijdensRonde = mutableListOf<Double>()

        val bevragingen = (1..5).map { nummer ->
            Multi.createFrom().item(nummer)
                .onItem().call { _ -> Uni.createFrom().voidItem().onItem().delayIt().by(Duration.ofMillis(20)) }
                .onItem().invoke { _ -> synchronized(wachtendTijdensRonde) { wachtendTijdensRonde += wachtend(Grens.RONDE) } }
        }

        assertEquals((1..5).toSet(), bulkhead.ronde(bevragingen).collect().asList().await().atMost(Duration.ofSeconds(5)).toSet())
        assertEquals(3.0, wachtendTijdensRonde.first())
        assertEquals(0.0, wachtend(Grens.RONDE))
        assertEquals(3L, gewacht(Grens.RONDE))
    }

    @Test
    fun `een geannuleerde ronde laat geen wachtenden achter`() {
        OphaalrondeMeting.registreer(emptySet()) { Circuitstand.NORMAAL }
        val bulkhead = MagazijnAggregatieBulkhead(maxConcurrent = 1, maxParallelPerRonde = 1, maxWachttijdMs = 1000)

        val volger = bulkhead.ronde(List(4) { Multi.createFrom().nothing<Int>() }).subscribe().withSubscriber(AssertSubscriber.create(10))

        assertEquals(3.0, wachtend(Grens.RONDE))

        volger.cancel()

        assertEquals(0.0, wachtend(Grens.RONDE))
    }

    @Test
    fun `een bevraging die op een permit van een andere ronde wacht, is te zien tot haar budget op is`() {
        OphaalrondeMeting.registreer(emptySet()) { Circuitstand.NORMAAL }
        val bulkhead = MagazijnAggregatieBulkhead(maxConcurrent = 1, maxParallelPerRonde = 1, maxWachttijdMs = 200)
        val bezet = bulkhead.begrensd("bezet", { Uni.createFrom().item("verlopen") }, { Uni.createFrom().nothing() })
            .subscribe().with { }

        assertEquals(0.0, wachtend(Grens.TOTAAL), "wie meteen een permit krijgt, wacht niet")

        val wachter = bulkhead.begrensd("wacht", { Uni.createFrom().item("verlopen") }, { Uni.createFrom().item("ok") })
            .subscribeAsCompletionStage()

        assertEquals(1.0, wachtend(Grens.TOTAAL))
        assertEquals("verlopen", wachter.get())
        assertEquals(0.0, wachtend(Grens.TOTAAL))
        assertEquals(1L, gewacht(Grens.TOTAAL))
        assertTrue(registry.get("fbs.magazijn.bevraging.wachttijd").tag("grens", "totaal").timer().totalTime(java.util.concurrent.TimeUnit.MILLISECONDS) >= 200)

        bezet.cancel()
    }

    private fun circuit(magazijn: String): Double = registry.get("fbs.magazijn.circuit").tag("magazijn", magazijn).gauge().value()

    private fun wachtend(grens: Grens): Double =
        registry.get("fbs.magazijn.bevraging.wachtend").tag("grens", grens.label).gauge().value()

    private fun gewacht(grens: Grens): Long =
        registry.get("fbs.magazijn.bevraging.wachttijd").tag("grens", grens.label).timer().count()

    private fun rondes(): Map<String?, Long> =
        registry.find("fbs.ophaalronde").timers().filter { it.count() > 0 }.associate { it.id.getTag("uitkomst") to it.count() }

    private companion object {
        @JvmStatic
        fun slotevents(): List<Arguments> = listOf(
            Arguments.of(gereed(geslaagd = 0, mislukt = 0, nietOpgehaald = 0), "volledig"),
            Arguments.of(gereed(geslaagd = 1, mislukt = 0, nietOpgehaald = 0), "volledig"),
            Arguments.of(gereed(geslaagd = 3, mislukt = 0, nietOpgehaald = 0), "volledig"),
            Arguments.of(gereed(geslaagd = 2, mislukt = 1, nietOpgehaald = 0), "gedeeltelijk"),
            Arguments.of(gereed(geslaagd = 2, mislukt = 0, nietOpgehaald = 1), "gedeeltelijk"),
            Arguments.of(gereed(geslaagd = 0, mislukt = 1, nietOpgehaald = 2), "mislukt"),
            Arguments.of(OphalenMisluktVoorBevraging("weg", "ref"), "mislukt"),
            Arguments.of(OphalenMisluktNaBevraging("weg", 2, 0, 0, 2, "ref"), "mislukt"),
            Arguments.of(null, "afgebroken"),
        )

        private fun gereed(geslaagd: Int, mislukt: Int, nietOpgehaald: Int) =
            OphalenGereed(0, geslaagd, mislukt, nietOpgehaald, geslaagd + mislukt + nietOpgehaald)
    }
}
