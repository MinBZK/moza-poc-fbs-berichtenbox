package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.InstellingenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Instelling
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Instellingenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnlezer

/** De instellingen van het eigen magazijn die aandacht vragen, gelezen op zijn beheerpoort. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class InstellingenResource(private val magazijn: Magazijnlezer) : InstellingenApi {

    override fun getInstellingen(): Instellingenlijst {
        val gelezen = magazijn.lees(WAT) { instellingen(it) }

        val meldingen = gelezen.meldingen.verplicht().map {
            val melding = it.verplicht()

            Instelling(melding.code.verplicht(), soort(melding.soort.verplicht()), melding.instelling.verplicht())
        }

        return Instellingenlijst(meldingen, Links(Link("/api/v1/instellingen")))
    }

    private fun <T : Any> T?.verplicht(): T = magazijn.verplicht(WAT, this)

    // Een soort van een nieuwer magazijn telt als onveilig: liever een melding te zwaar dan een gemiste.
    private fun soort(naam: String): Instelling.SoortEnum =
        Instelling.SoortEnum.entries.firstOrNull { it.name == naam } ?: Instelling.SoortEnum.ONVEILIG

    private companion object {
        const val WAT = "Instellingen"
    }
}
