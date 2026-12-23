package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.jboss.logging.Logger

/**
 * Leest bij het eigen magazijn, met het token van dit portaal, en maakt van elke mislukking een 502 die
 * zegt of opnieuw proberen zin heeft.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Magazijnlezer(
    @param:RestClient private val magazijn: MagazijnClient,
    private val verbinding: Magazijnverbinding,
) {

    private val log = Logger.getLogger(Magazijnlezer::class.java)

    /** [wat] is het onderdeel zoals de log het noemt, met een hoofdletter. */
    fun <T : Any> lees(wat: String, vraag: MagazijnClient.(autorisatie: String?) -> T?): T {
        if (!verbinding.ingericht) throw configuratiefout(wat, "is niet ingesteld (MAGAZIJN_BEHEERPOORT_URL)")

        return try {
            magazijn.vraag(verbinding.autorisatie)
        } catch (e: WebApplicationException) {
            throw foutantwoord(wat, e)
        } catch (e: ProcessingException) {
            throw ketenfout(wat, "was niet bereikbaar of gaf een onleesbaar antwoord", e)
        } ?: throw ketenfout(wat, "gaf een leeg antwoord")
    }

    /** Een verplicht veld uit het antwoord. */
    fun <T : Any> verplicht(wat: String, waarde: T?): T = waarde ?: throw ketenfout(wat, "gaf een onvolledig antwoord")

    private fun foutantwoord(wat: String, e: WebApplicationException): FbsFoutException = when (val status = e.response.status) {
        UNAUTHORIZED, FORBIDDEN -> configuratiefout(wat, "weigert het token (HTTP $status, BEHEERPORTAAL_TOKEN)", e)
        // De client meldt een body die hij niet kan lezen met de status van het antwoord zelf.
        in GESLAAGD -> ketenfout(wat, "gaf een onleesbaar antwoord", e)
        else -> ketenfout(wat, "antwoordde met HTTP $status", e)
    }

    private fun ketenfout(wat: String, fout: String, oorzaak: Exception? = null): FbsFoutException =
        bronfout(Foutcode.KETEN_FOUT, wat, fout, oorzaak)

    private fun configuratiefout(wat: String, fout: String, oorzaak: Exception? = null): FbsFoutException =
        bronfout(Foutcode.CONFIGURATIE_MISMATCH, wat, fout, oorzaak)

    private fun bronfout(code: Foutcode, wat: String, fout: String, oorzaak: Exception?): FbsFoutException {
        log.warnf("%s niet gelezen: het magazijn %s%s", wat, fout, oorzaak?.let { ": ${it.javaClass.simpleName}" }.orEmpty())

        return FbsFoutException(code, Response.Status.BAD_GATEWAY, "Het magazijn $fout", oorzaak)
    }

    private companion object {
        const val UNAUTHORIZED = 401
        const val FORBIDDEN = 403
        val GESLAAGD = 200..299
    }
}
