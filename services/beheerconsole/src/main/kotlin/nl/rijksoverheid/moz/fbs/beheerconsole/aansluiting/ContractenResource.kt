package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.ContractenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Contract
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Contractenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.ContractenClient
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnverbinding
import org.eclipse.microprofile.rest.client.inject.RestClient
import java.time.Clock

/**
 * De FSC-contracten van het eigen magazijn. Niet elk magazijn gebruikt FSC, dus zonder adres is het
 * antwoord "niet ingericht" en geen fout.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class ContractenResource(
    @param:RestClient private val doorgeefluik: ContractenClient,
    private val verbinding: Magazijnverbinding,
    private val magazijn: MagazijnRolvoorvoegsel,
    private val klok: Clock,
) : ContractenApi {

    private val bron = Bronlezer("De FSC-manager", "Contracten")

    override fun getContracten(): Contractenlijst =
        Contractenlijst(verbinding.contractenIngericht, if (verbinding.contractenIngericht) lees() else emptyList(), LINKS)

    private fun lees(): List<Contract> {
        val contracten = bron.verplicht(bron.lees { doorgeefluik.contracten(verbinding.autorisatie, MAXIMUM) }.contracts)

        // De manager bladert in v2.5.2 niet betrouwbaar. Een volle pagina kan dus afgekapt zijn, en dan
        // mist misschien juist het contract dat verlopen is.
        if (contracten.size >= MAXIMUM) throw bron.ketenfout("heeft meer contracten dan het portaal kan lezen ($MAXIMUM)")

        return Contractoverzicht(magazijn.oin, bron, klok.instant()).van(contracten)
    }

    private companion object {
        /** Het meeste dat de manager in één keer geeft. */
        const val MAXIMUM = 1000

        val LINKS = Links(Link("/api/v1/contracten"))
    }
}
