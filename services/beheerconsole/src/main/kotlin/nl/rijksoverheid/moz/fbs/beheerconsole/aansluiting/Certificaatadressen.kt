package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.util.Optional

/**
 * De adressen uit `MAGAZIJN_CERTIFICATEN`: `<naam>=<host>:<poort>`, met komma's ertussen. Een regel die
 * niet klopt, houdt de start tegen; anders ontbreekt er stil een certificaat op het scherm.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Certificaatadressen(
    @ConfigProperty(name = "beheerconsole.magazijn.certificaten") instelling: Optional<String>,
) {

    private val regels = instelling.orElse("").split(',').map(String::trim).filter(String::isNotEmpty)

    /** Per naam het adres, in de volgorde van de instelling. */
    val adressen: Map<String, Tlsadres> by lazy {
        val gelezen = regels.map(::lees)
        val dubbel = gelezen.groupingBy { it.first }.eachCount().filterValues { it > 1 }.keys

        require(dubbel.isEmpty()) { "MAGAZIJN_CERTIFICATEN noemt een naam vaker dan één keer: ${dubbel.joinToString()}" }

        gelezen.toMap()
    }

    fun controleer(@Observes start: StartupEvent) {
        adressen
    }

    private fun lees(regel: String): Pair<String, Tlsadres> {
        val delen = VORM.matchEntire(regel)?.destructured
        val poort = delen?.component3()?.toIntOrNull()?.takeIf { it in POORTEN }

        requireNotNull(poort) { "MAGAZIJN_CERTIFICATEN: '$regel' klopt niet, verwacht <naam>=<host>:<poort>" }

        val (naam, host) = delen

        return naam.trim() to Tlsadres(host, poort)
    }

    private companion object {
        val VORM = Regex("""([^=]*[^=\s][^=]*)=\s*([^\s:/@=]+):(\d{1,5})""")

        val POORTEN = 1..65535
    }
}
