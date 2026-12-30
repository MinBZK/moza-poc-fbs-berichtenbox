package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** Elke test leest zijn eigen registry; de globale telt over testklassen heen door. */
class OpgehaaldeBerichtenMetingTest {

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
    fun `na de start staat elk magazijn klaar op 0`(aantal: Int) {
        val magazijnen = (1..aantal).map { "berichten-start-$aantal-$it" }.toSet()

        OpgehaaldeBerichtenMeting.registreer(magazijnen)

        assertEquals(magazijnen.associateWith { 0.0 }, magazijnen.associateWith(::geteld))
    }

    @Test
    fun `berichten tellen op bij hun eigen magazijn, ook over rondes heen`() {
        OpgehaaldeBerichtenMeting.opgehaald("berichten-a", 3)
        OpgehaaldeBerichtenMeting.opgehaald("berichten-a", 3)
        OpgehaaldeBerichtenMeting.opgehaald("berichten-b", 1)
        OpgehaaldeBerichtenMeting.opgehaald("berichten-c", 0)

        assertEquals(listOf(6.0, 1.0, 0.0), listOf("berichten-a", "berichten-b", "berichten-c").map(::geteld))
    }

    private fun geteld(magazijnId: String): Double =
        registry.get("fbs.berichten.opgehaald").tag("magazijn", magazijnId).counter().count()
}
