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

    private fun lees(): List<Afhankelijkheid> = Bereikbaarheid(bron).van(meetgegevens.lees(bron, aantallen()), meetgegevens.lees(bron, laatsteKeer()))

    /**
     * `increase` rekent door op oude metingen, dus een magazijn dat wegvalt zou nog een kwartier bereikbaar lijken.
     * Daarom moet minstens één pod een meting binnen [Meetgegevens.VERS] hebben. Tellingen van een pod die weg is, blijven het
     * kwartier meetellen, zodat een herstart een storing niet wist. De terugval op 0 is voor een magazijn dat net
     * start: `increase` geeft pas iets bij twee metingen.
     */
    private fun aantallen(): String {
        val reeks = reeks()
        val vers = "$PER_OORZAAK (last_over_time($reeks[${Meetgegevens.VERS}]))"

        return "$PER_OORZAAK (increase($reeks[15m])) and $vers or $vers * 0"
    }

    /**
     * Wanneer er voor het laatst een aanroep bijkwam, in seconden sinds 1970, en 0 als dat dit kwartier niet gebeurde.
     * De vraag vergelijkt elke halve minuut de telling met die van een halve minuut eerder. Geen `increase`: die
     * heeft een venster van minuten nodig, en zolang een geslaagde aanroep daarin valt, lijkt hij recent.
     *
     * Na een gat in de metingen telt de eerste meting erna, vandaar het ruime venster. Een lagere telling is een
     * herstart: staat er dan al iets, dan zijn dat nieuwe aanroepen. Krijgt de herstarte pod een eigen reeks, dan
     * tellen aanroepen van vóór zijn eerste meting niet mee, net als bij `increase`.
     */
    private fun laatsteKeer(): String {
        val reeks = reeks() + "[15m]"
        val nu = "last_over_time($reeks)"
        val nieuw = "($nu != bool last_over_time($reeks offset 30s)) * ($nu > bool 0)"

        return "max by (afhankelijkheid, kant, oorzaak) (max_over_time((time() * $nieuw)[15m:30s]))"
    }

    private fun reeks() = "fbs_afhankelijkheid_aanroep_seconds_count" + meetgegevens.selectie()

    private companion object {
        const val PER_OORZAAK = "sum by (afhankelijkheid, kant, oorzaak)"

        val LINKS = Links(Link("/api/v1/afhankelijkheden"))
    }
}
