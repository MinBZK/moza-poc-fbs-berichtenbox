package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.exception.isAfgebrokenAntwoord
import org.jboss.logging.Logger

/**
 * Maakt van elke mislukking bij het bevragen van een bron een 502 die zegt of opnieuw proberen zin heeft.
 * [bron] is de bron in een zin, zoals "Het magazijn"; [wat] het onderdeel zoals de log het noemt, en
 * [toegangsmiddel] waarmee het portaal zich daar meldt.
 */
class Bronlezer(private val bron: String, private val wat: String, private val toegangsmiddel: String) {

    private val log = Logger.getLogger(Bronlezer::class.java)

    /** [weigering] maakt van een foutantwoord een eigen fout, voor een bron die de gebruiker iets te zeggen heeft. */
    fun <T : Any> lees(weigering: (WebApplicationException) -> FbsFoutException? = { null }, vraag: () -> T?): T = try {
        vraag()
    } catch (e: WebApplicationException) {
        throw weigering(e) ?: foutantwoord(e)
    } catch (e: ProcessingException) {
        throw ketenfout("was niet bereikbaar of gaf een onleesbaar antwoord", e)
    } catch (e: RuntimeException) {
        throw if (isAfgebrokenAntwoord(e)) ketenfout("verbrak de verbinding vóór het einde van zijn antwoord", e) else e
    } ?: throw ketenfout("gaf een leeg antwoord")

    /** Een verplicht veld uit het antwoord. */
    fun <T : Any> verplicht(waarde: T?): T = waarde ?: throw ketenfout("gaf een onvolledig antwoord")

    fun ketenfout(fout: String, oorzaak: Exception? = null): FbsFoutException = bronfout(Foutcode.KETEN_FOUT, fout, oorzaak)

    fun configuratiefout(fout: String, oorzaak: Exception? = null): FbsFoutException =
        bronfout(Foutcode.CONFIGURATIE_MISMATCH, fout, oorzaak)

    private fun foutantwoord(e: WebApplicationException): FbsFoutException = when (val status = e.response.status) {
        UNAUTHORIZED, FORBIDDEN -> configuratiefout("weigert $toegangsmiddel (HTTP $status)", e)
        // De client meldt een body die hij niet kan lezen met de status van het antwoord zelf.
        in GESLAAGD -> ketenfout("gaf een onleesbaar antwoord", e)
        else -> ketenfout("antwoordde met HTTP $status", e)
    }

    private fun bronfout(code: Foutcode, fout: String, oorzaak: Exception?): FbsFoutException {
        val melding = "$bron $fout"

        log.warnf("%s niet gelezen: %s%s", wat, melding.replaceFirstChar(Char::lowercase), oorzaak?.let { ": ${it.javaClass.simpleName}" }.orEmpty())

        return FbsFoutException(code, Response.Status.BAD_GATEWAY, melding, oorzaak)
    }

    private companion object {
        const val UNAUTHORIZED = 401
        const val FORBIDDEN = 403
        val GESLAAGD = 200..299
    }
}
