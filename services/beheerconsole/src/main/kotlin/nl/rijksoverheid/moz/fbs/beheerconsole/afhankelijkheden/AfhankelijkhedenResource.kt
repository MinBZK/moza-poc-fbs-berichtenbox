package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.AfhankelijkhedenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afhankelijkhedenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afhankelijkheid
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer

/**
 * Of de diensten die het eigen magazijn aanroept bereikbaar zijn, volgens de meetgegevens in Prometheus.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class AfhankelijkhedenResource(
    private val verbinding: Monitoringverbinding,
    private val meetgegevens: Meetgegevens,
) : AfhankelijkhedenApi {

    private val bron = Bronlezer("Prometheus", "Afhankelijkheden", "het portaal")

    override fun getAfhankelijkheden(): Afhankelijkhedenlijst =
        Afhankelijkhedenlijst(verbinding.ingericht, verbinding.omgeving, if (verbinding.ingericht) lees() else emptyList(), LINKS)
            .dashboardUrl(verbinding.dashboard())

    private fun lees(): List<Afhankelijkheid> = Bereikbaarheid(bron).van(meetgegevens.lees(bron, vraag()))

    /**
     * `increase` rekent door op oude metingen, dus een magazijn dat wegvalt zou nog een kwartier bereikbaar lijken.
     * Daarom moet minstens één pod een meting binnen [Meetgegevens.VERS] hebben. Tellingen van een pod die weg is, blijven het
     * kwartier meetellen, zodat een herstart een storing niet wist. De terugval op 0 is voor een magazijn dat net
     * start: `increase` geeft pas iets bij twee metingen.
     */
    private fun vraag(): String {
        val reeks = "fbs_afhankelijkheid_aanroep_seconds_count" + meetgegevens.selectie()
        val vers = "$PER_OORZAAK (last_over_time($reeks[${Meetgegevens.VERS}]))"

        return "$PER_OORZAAK (increase($reeks[15m])) and $vers or $vers * 0"
    }

    private companion object {
        const val PER_OORZAAK = "sum by (afhankelijkheid, kant, oorzaak)"

        val LINKS = Links(Link("/api/v1/afhankelijkheden"))
    }
}
