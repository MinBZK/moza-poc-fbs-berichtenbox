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
import nl.rijksoverheid.moz.fbs.common.FoutBeschrijving
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.jboss.logging.Logger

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

    private val log = Logger.getLogger(AfhankelijkhedenResource::class.java)

    private val bron = Bronlezer("Prometheus", "Afhankelijkheden", "het portaal")

    override fun getAfhankelijkheden(): Afhankelijkhedenlijst =
        Afhankelijkhedenlijst(verbinding.ingericht, verbinding.omgeving, if (verbinding.ingericht) lees() else emptyList(), LINKS)
            .dashboardUrl(verbinding.dashboard())

    private fun lees(): List<Afhankelijkheid> {
        val antwoord = bron.lees { prometheus.vraag(vraag()) }

        if (antwoord.status != "success" || antwoord.data?.resultType != "vector") throw bron.ketenfout("gaf geen geslaagd antwoord")

        // Zo meldt Prometheus dat een deel van de gegevens ontbreekt, en dan kan juist de storing ontbreken.
        if (!antwoord.warnings.isNullOrEmpty()) {
            log.warnf("Prometheus waarschuwde: %s", FoutBeschrijving.saneer(antwoord.warnings.first(), MAX_WAARSCHUWING))

            throw bron.ketenfout("gaf een onvolledig antwoord, met waarschuwingen")
        }

        return Bereikbaarheid(bron).van(bron.verplicht(antwoord.data.result))
    }

    /**
     * `increase` rekent door op oude metingen, dus een magazijn dat wegvalt zou nog een kwartier bereikbaar lijken.
     * Daarom moet minstens één pod een meting binnen [VERS] hebben. Tellingen van een pod die weg is, blijven het
     * kwartier meetellen, zodat een herstart een storing niet wist. De terugval op 0 is voor een magazijn dat net
     * start: `increase` geeft pas iets bij twee metingen.
     */
    private fun vraag(): String {
        val omgeving = verbinding.omgeving.replace("\\", "\\\\").replace("\"", "\\\"")

        val reeks = "fbs_afhankelijkheid_aanroep_seconds_count" +
            "{dienst=\"berichtenmagazijn\", omgeving=\"$omgeving\", magazijn=\"${magazijn.oin}\"}"
        val vers = "$PER_OORZAAK (last_over_time($reeks[$VERS]))"

        return "$PER_OORZAAK (increase($reeks[15m])) and $vers or $vers * 0"
    }

    private companion object {
        const val PER_OORZAAK = "sum by (afhankelijkheid, kant, oorzaak)"

        /** Ruimer dan een gemiste scrape. */
        const val VERS = "2m"

        const val MAX_WAARSCHUWING = 300

        val LINKS = Links(Link("/api/v1/afhankelijkheden"))
    }
}
