package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.api.MeldingenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Melding
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Meldingenoverzicht
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import java.time.Clock

/** Het scherm leest hier; Alertmanager stuurt naar de beheerpoort ([MeldingenWebhook]). */
@RolesAllowed(Rol.MEEKIJKER)
class MeldingenResource(private val register: Meldingenregister, private val klok: Clock) : MeldingenApi {

    override fun getMeldingen(): Meldingenoverzicht =
        Meldingenoverzicht(register.lijst().map(::melding), klok.instant(), register.volledigVanaf, LINKS)
            .laatsteHartslag(register.laatsteHartslag)

    private fun melding(m: Meldingenregister.Melding) =
        Melding(m.id, m.naam, if (m.actief) Melding.StatusEnum.ACTIEF else Melding.StatusEnum.OPGELOST, m.labels, m.begonnenOp, m.laatstOntvangenOp)
            .ernst(m.ernst)
            .samenvatting(m.samenvatting)
            .beschrijving(m.beschrijving)
            .handleiding(m.handleiding)
            .opgelostOp(m.opgelostOp)

    private companion object {
        val LINKS = Links(Link("/api/v1/meldingen"))
    }
}
