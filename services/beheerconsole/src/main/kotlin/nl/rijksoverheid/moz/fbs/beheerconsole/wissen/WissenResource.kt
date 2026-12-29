package nl.rijksoverheid.moz.fbs.beheerconsole.wissen

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.Meetgegevens
import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.Monitoringverbinding
import nl.rijksoverheid.moz.fbs.beheerconsole.api.WissenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Wisoverzicht
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import java.time.Instant

/** Of het definitief wissen van verwijderde berichten loopt, volgens de meetgegevens in Prometheus. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class WissenResource(
    private val verbinding: Monitoringverbinding,
    private val meetgegevens: Meetgegevens,
) : WissenApi {

    private val bron = Bronlezer("Prometheus", "Wissen", "het portaal")

    override fun getWissen(): Wisoverzicht {
        // De gegenereerde lijst begint leeg, en dat leest als "geen fouten"; zonder meting is dat niet bekend.
        val overzicht = Wisoverzicht(verbinding.ingericht, verbinding.omgeving, LINKS)
            .dashboardUrl(verbinding.dashboard())
            .fouten(null)

        if (!verbinding.ingericht) return overzicht

        return Wisstand(bron, Instant.now()).vul(overzicht, meetgegevens.lees(bron, Wisvraag.voor(meetgegevens.selectie())))
    }

    private companion object {
        val LINKS = Links(Link("/api/v1/wissen"))
    }
}
