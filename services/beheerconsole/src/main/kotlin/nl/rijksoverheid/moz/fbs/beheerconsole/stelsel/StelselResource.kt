package nl.rijksoverheid.moz.fbs.beheerconsole.stelsel

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.StelselApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Ondertekening
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Organisatie
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Stelseloverzicht
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol

@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.STELSEL)
@RolesAllowed(Rol.MEEKIJKER)
class StelselResource(private val bron: Stelseldocumentbron) : StelselApi {

    override fun getStelseloverzicht(): Stelseloverzicht {
        val gelezen = bron.haal()
        val organisaties = gelezen.inhoud?.organisaties.orEmpty().map(::organisatie)

        return Stelseloverzicht(gelezen.uitkomst.alsVerificatie(), organisaties, LINKS)
            .document(gelezen.inhoud?.alsDocumentgegevens())
            .ondertekening(gelezen.ondertekening?.let(::ondertekening))
    }

    private fun ondertekening(o: Stelseldocumentlezer.Ondertekening) =
        Ondertekening(o.kid, o.onderwerp, o.certificaatGeldigTot)

    private fun organisatie(o: Stelseldocumentlezer.Organisatie) = Organisatie(o.oin, o.naam, o.magazijnUrl)

    private companion object {
        /** Relatief, zonder schema en host: die verschillen per omgeving achter de gateway. */
        val LINKS = Links(Link("/api/v1/stelsel"))
    }
}
