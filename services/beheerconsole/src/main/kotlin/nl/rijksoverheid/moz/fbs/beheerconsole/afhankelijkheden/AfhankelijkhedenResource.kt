package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.AfhankelijkhedenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afhankelijkhedenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afhankelijkheid
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import org.eclipse.microprofile.rest.client.inject.RestClient

/**
 * Of de diensten die het eigen magazijn aanroept bereikbaar zijn, volgens de meetgegevens in Prometheus. De
 * OIN in de vraag is een filter en geen afscherming: wie bij die Prometheus kan, ziet elk magazijn.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class AfhankelijkhedenResource(
    @param:RestClient private val prometheus: PrometheusClient,
    private val verbinding: Monitoringverbinding,
    private val magazijn: MagazijnRolvoorvoegsel,
) : AfhankelijkhedenApi {

    private val bron = Bronlezer("Prometheus", "Afhankelijkheden", "het portaal")

    override fun getAfhankelijkheden(): Afhankelijkhedenlijst =
        Afhankelijkhedenlijst(verbinding.ingericht, verbinding.omgeving, if (verbinding.ingericht) lees() else emptyList(), LINKS)
            .dashboardUrl(verbinding.dashboard())

    private fun lees(): List<Afhankelijkheid> {
        val antwoord = bron.lees { prometheus.vraag(vraag()) }

        return Bereikbaarheid(bron).van(bron.verplicht(antwoord.data?.result))
    }

    private fun vraag(): String {
        val omgeving = verbinding.omgeving.replace("\\", "\\\\").replace("\"", "\\\"")

        return "sum by (afhankelijkheid, kant, oorzaak) (increase(fbs_afhankelijkheid_aanroep_seconds_count" +
            "{dienst=\"berichtenmagazijn\", omgeving=\"$omgeving\", magazijn=\"${magazijn.oin}\"}[15m]))"
    }

    private companion object {
        val LINKS = Links(Link("/api/v1/afhankelijkheden"))
    }
}
