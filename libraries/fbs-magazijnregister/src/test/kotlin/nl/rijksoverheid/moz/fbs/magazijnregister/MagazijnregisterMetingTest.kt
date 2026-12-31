package nl.rijksoverheid.moz.fbs.magazijnregister

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI

class MagazijnregisterMetingTest {

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3])
    fun `elk ingeschreven magazijn heeft een eigen reeks met OIN en naam, zonder adres`(aantal: Int) {
        val inschrijvingen = INSCHRIJVINGEN.take(aantal)
        val registry = SimpleMeterRegistry()

        VastRegister(inschrijvingen).registreerMeting(registry)

        val reeksen = registry.meters.associate { meter ->
            meter.id.tags.associate { it.key to it.value } to registry.get(meter.id.name).tags(meter.id.tags).gauge().value()
        }

        assertEquals(inschrijvingen.associate { mapOf("oin" to it.oin.waarde, "naam" to it.naam) to 1.0 }, reeksen)
        assertEquals(if (aantal == 0) emptySet() else setOf("fbs.magazijnregister.magazijn"), registry.meters.map { it.id.name }.toSet())
    }

    private class VastRegister(private val inschrijvingen: List<Magazijninschrijving>) : Magazijnregister {

        override fun alle(): Collection<Magazijninschrijving> = inschrijvingen

        override fun voorOin(oin: Oin): Magazijninschrijving? = inschrijvingen.find { it.oin == oin }
    }

    private companion object {
        // Twee organisaties met dezelfde naam: de OIN houdt hun reeksen uit elkaar.
        val INSCHRIJVINGEN = listOf(
            "00000000000000100000" to "RVO",
            "00000001823288444000" to "Belastingdienst",
            "00000001003214345000" to "Belastingdienst",
        ).map { (oin, naam) -> Magazijninschrijving(Oin(oin), URI("https://magazijn.example"), naam) }
    }
}
