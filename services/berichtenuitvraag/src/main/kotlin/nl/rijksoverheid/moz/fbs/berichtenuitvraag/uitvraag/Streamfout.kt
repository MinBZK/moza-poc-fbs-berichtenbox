package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor

/**
 * De fout waarmee een SSE-stream naar buiten eindigt. Is het antwoord al begonnen, dan logt Quarkus
 * REST hem zelf op error, met de meldingen van de hele keten; daarin kan een bericht geciteerd staan.
 *
 * Een [WebApplicationException] blijft wat hij is: vóór het eerste event bepaalt hij de status van
 * het antwoord, en de sessiecache maakt hem met een vaste melding en zonder cause.
 */
internal fun streamfout(fout: Throwable): Throwable = fout as? WebApplicationException ?: Foutspoor.van(fout)
