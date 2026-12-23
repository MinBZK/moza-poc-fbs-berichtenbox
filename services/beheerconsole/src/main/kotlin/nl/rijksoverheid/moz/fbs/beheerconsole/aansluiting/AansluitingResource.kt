package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.AansluitingApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Aansluiting
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Inschrijving
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.Stelseldocumentbron
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.alsDocumentgegevens
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.alsVerificatie
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol

/**
 * Hoe het eigen magazijn in het stelseldocument staat. De OIN is die waar ook de rollen aan hangen,
 * zodat een beheerder nooit de inschrijving van een ander magazijn ziet dan waarvoor hij de rol heeft.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class AansluitingResource(
    private val bron: Stelseldocumentbron,
    private val magazijn: MagazijnRolvoorvoegsel,
) : AansluitingApi {

    override fun getAansluiting(): Aansluiting {
        val gelezen = bron.haal()
        val eigen = gelezen.inhoud?.organisaties?.firstOrNull { it.oin == magazijn.oin }

        return Aansluiting(magazijn.oin, gelezen.uitkomst.alsVerificatie(), LINKS)
            .inschrijving(eigen?.let { Inschrijving(it.naam, it.magazijnUrl) })
            .document(gelezen.inhoud?.alsDocumentgegevens())
    }

    private companion object {
        val LINKS = Links(Link("/api/v1/aansluiting"))
    }
}
