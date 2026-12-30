package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.Arguments.arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource

/** Elke test leest zijn eigen registry; de globale telt over testklassen heen door. */
class BerichtenboxMetingTest {

    private val registry = SimpleMeterRegistry()

    @BeforeEach
    fun koppel() {
        Metrics.addRegistry(registry)
        BerichtenboxMeting.registreer()
    }

    @AfterEach
    fun ontkoppel() {
        Metrics.removeRegistry(registry)
    }

    @Test
    fun `na de start staat elke uitkomst klaar op 0`() {
        assertEquals(
            mapOf("geleverd" to 0.0, "niet_opgehaald" to 0.0, "ophalen_bezig" to 0.0, "ophalen_mislukt" to 0.0, "storing" to 0.0),
            tellers(),
        )
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(ints = [0])
    fun `een geleverde eerste pagina telt`(pagina: Int?) {
        assertEquals("lijst", BerichtenboxMeting.lijst(pagina) { "lijst" })

        assertEquals(mapOf("geleverd" to 1.0), tellers().filterValues { it > 0 })
    }

    @Test
    fun `doorbladeren telt niet, ook niet als het mislukt`() {
        BerichtenboxMeting.lijst(1) { "lijst" }
        assertThrows<SessiecacheException.Onbereikbaar> { BerichtenboxMeting.lijst(2) { throw SessiecacheException.Onbereikbaar("weg") } }

        assertEquals(emptyMap<String, Double>(), tellers().filterValues { it > 0 })
    }

    @ParameterizedTest
    @MethodSource("fouten")
    fun `een niet geleverde lijst telt per oorzaak en geeft de fout ongewijzigd door`(fout: Exception, uitkomst: String) {
        assertSame(fout, assertThrows<Exception> { BerichtenboxMeting.lijst(null) { throw fout } })

        assertEquals(mapOf(uitkomst to 1.0), tellers().filterValues { it > 0 })
    }

    @Test
    fun `twee keer sluiten telt één keer`() {
        val vooraf = open()
        val sluit = BerichtenboxMeting.geopend()
        val sluitAndere = BerichtenboxMeting.geopend()
        assertEquals(vooraf + 2, open())

        sluit()
        sluit()

        assertEquals(vooraf + 1, open())
        sluitAndere()
        assertEquals(vooraf, open())
    }

    @Test
    fun `opnieuw registreren houdt één gauge over`() {
        BerichtenboxMeting.registreer()

        assertEquals(1, registry.find("fbs.berichtenbox.open").gauges().size)
    }

    private fun open() = registry.get("fbs.berichtenbox.open").gauge().value()

    private fun tellers() = registry.find("fbs.lijst.opgevraagd").counters().associate { checkNotNull(it.id.getTag("uitkomst")) to it.count() }

    private companion object {
        @JvmStatic
        fun fouten(): List<Arguments> = listOf(
            arguments(SessiecacheException.NogNietGevuld("x"), "niet_opgehaald"),
            arguments(SessiecacheException.OphalenBezig("x"), "ophalen_bezig"),
            arguments(SessiecacheException.OphalenMislukt("x"), "ophalen_mislukt"),
            arguments(SessiecacheException.Onbereikbaar("x"), "storing"),
            arguments(SessiecacheException.Onleesbaar("x"), "storing"),
            arguments(IllegalStateException("x"), "storing"),
        )
    }
}
