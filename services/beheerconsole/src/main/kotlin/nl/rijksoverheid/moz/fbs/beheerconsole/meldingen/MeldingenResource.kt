package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import io.vertx.core.http.HttpServerRequest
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

class MeldingenResource(
    private val register: Meldingenregister,
    private val toegang: Meldingtoegang,
    private val verzoek: HttpServerRequest,
) : MeldingenApi {

    private val log = Logger.getLogger(MeldingenResource::class.java)

    override fun getMeldingen(): Meldingenoverzicht = Meldingenoverzicht(register.lijst().map(::melding), LINKS)

    // De bean-validatie van het bericht gaat vóór deze methode: een ongeldig bericht zonder token
    // krijgt een 400, geen 401. Het schema is publiek (/openapi.json), dus dat verraadt niets.
    override fun ontvangMeldingen(bericht: AlertmanagerBericht) {
        if (!toegang.toegestaan(verzoek.getHeader("Authorization"))) {
            log.warnf("Meldingen geweigerd: geen geldig token, van %s", verzoek.remoteAddress()?.host() ?: "onbekend")

            throw FbsFoutException(Foutcode.GEEN_TOEGANG, Response.Status.UNAUTHORIZED, "Geen geldig token voor meldingen")
        }

        val binnenkomend = bericht.alerts.orEmpty().map(::binnenkomend)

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

    private companion object {
        val LINKS = Links(Link("/api/v1/meldingen"))
    }
}
