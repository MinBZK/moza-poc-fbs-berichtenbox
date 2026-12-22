package nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag

import io.opentelemetry.api.trace.Span
import jakarta.ws.rs.ForbiddenException
import nl.rijksoverheid.moz.fbs.kern.identificatie.Identificatienummer
import org.jboss.logging.Logger

/**
 * Centrale plek voor de ontvanger-check op een bericht: het bericht moet
 * matchen met de ontvanger uit de `X-Ontvanger`-header. Door deze check op
 * één plek te houden, blijft een eventuele uitbreiding (rolgebaseerde
 * autorisatie, externe PDP) lokaal.
 *
 * Logging laat opzettelijk de `waarde` weg (kan een BSN zijn): alleen
 * `berichtId` + `ontvanger.type` is voor diagnose voldoende; de Problem-
 * response draagt de correlation-id voor support. De trace- en span-id wijzen
 * de regel in het logboek aan, waar de opgegeven ontvanger wel staat.
 */
internal object BerichtAutorisatie {

    private val log = Logger.getLogger(BerichtAutorisatie::class.java)

    fun vereisOntvanger(bericht: Bericht, ontvanger: Identificatienummer) {
        // Value-class equals over (type, waarde): één check vangt zowel
        // type-mismatch als waarde-mismatch, zonder dat callers het risico lopen
        // om één van beide te vergeten.
        if (bericht.ontvanger != ontvanger) {
            AutorisatieMeting.tel(AutorisatieMeting.Uitkomst.GEWEIGERD)

            val logregel = Span.current().spanContext
            log.warnf(
                "Autorisatie geweigerd: ontvanger-mismatch berichtId=%s berichtOntvangerType=%s headerOntvangerType=%s [%s:%s]",
                bericht.berichtId,
                bericht.ontvanger.type,
                ontvanger.type,
                logregel.traceId,
                logregel.spanId,
            )

            throw ForbiddenException("Geen toegang tot dit bericht")
        }

        AutorisatieMeting.tel(AutorisatieMeting.Uitkomst.TOEGESTAAN)
    }
}
