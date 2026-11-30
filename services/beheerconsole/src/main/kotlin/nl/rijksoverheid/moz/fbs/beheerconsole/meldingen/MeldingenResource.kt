package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.beheerconsole.api.MeldingenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.AlertmanagerBericht
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.AlertmanagerMelding
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Melding
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Meldingenoverzicht
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import org.jboss.logging.Logger

/** Het token is al gecontroleerd in [MeldingenFilters], vóór het lezen van de body. */
class MeldingenResource(private val register: Meldingenregister) : MeldingenApi {

    private val log = Logger.getLogger(MeldingenResource::class.java)

    override fun getMeldingen(): Meldingenoverzicht =
        Meldingenoverzicht(register.lijst().map(::melding), register.volledigVanaf, LINKS).laatsteHartslag(register.laatsteHartslag)

    override fun ontvangMeldingen(bericht: AlertmanagerBericht) {
        val meldingen = bericht.alerts.orEmpty()

        // De generator zet geen @NotNull op de elementen van de lijst.
        if (meldingen.any { it == null }) ongeldig("Een melding in 'alerts' is leeg")

        // De bean-validatie begrenst de waarden van labels en annotaties, niet hun namen.
        if (meldingen.any { m -> (m.labels.orEmpty().keys + m.annotations.orEmpty().keys).any { !NAAM.matches(it) } }) {
            ongeldig("Een label- of annotatienaam heeft niet de vorm van Prometheus")
        }

        val binnenkomend = meldingen.map(::binnenkomend)

        register.ontvang(binnenkomend)
        log.infof("%d melding(en) ontvangen (%s)", binnenkomend.size, bericht.status.value())
    }

    private fun binnenkomend(m: AlertmanagerMelding) = Meldingenregister.Binnenkomend(
        fingerprint = m.fingerprint,
        actief = m.status == AlertmanagerMelding.StatusEnum.FIRING,
        labels = m.labels.orEmpty(),
        annotaties = m.annotations.orEmpty(),
        begonnenOp = m.startsAt,
        geeindigdOp = m.endsAt,
    )

    private fun melding(m: Meldingenregister.Melding) =
        Melding(m.id, m.naam, if (m.actief) Melding.StatusEnum.ACTIEF else Melding.StatusEnum.OPGELOST, m.labels, m.begonnenOp, m.laatstOntvangenOp)
            .ernst(m.ernst)
            .samenvatting(m.samenvatting)
            .beschrijving(m.beschrijving)
            .handleiding(m.handleiding)
            .opgelostOp(m.opgelostOp)

    private fun ongeldig(detail: String): Nothing =
        throw FbsFoutException(Foutcode.ONGELDIG_VERZOEK, Response.Status.BAD_REQUEST, detail)

    private companion object {
        val LINKS = Links(Link("/api/v1/meldingen"))

        /** De vorm van een labelnaam in Prometheus, begrensd op 100 tekens. */
        val NAAM = Regex("^[a-zA-Z_][a-zA-Z0-9_]{0,99}$")
    }
}
