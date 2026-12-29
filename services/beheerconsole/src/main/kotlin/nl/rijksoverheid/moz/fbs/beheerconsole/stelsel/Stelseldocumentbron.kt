package nl.rijksoverheid.moz.fbs.beheerconsole.stelsel

import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Documentgegevens
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Verificatie
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.exception.duidKapotAntwoord
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.jboss.logging.Logger
import java.time.Clock

/** Haalt het stelseldocument op en verifieert het, voor elk scherm dat er iets uit toont. */
@ApplicationScoped
class Stelseldocumentbron(
    @param:RestClient private val stelselregister: StelselregisterClient,
    private val adres: StelselregisterAdres,
    private val lezer: Stelseldocumentlezer,
    private val klok: Clock,
) {

    private val log = Logger.getLogger(Stelseldocumentbron::class.java)

    /** Ook een ongeldig document komt terug, met de uitkomst erbij; zonder document volgt een 502. */
    fun haal(): Stelseldocumentlezer.Gelezen {
        if (!adres.ingericht) throw bronfout(Foutcode.CONFIGURATIE_MISMATCH, "is niet ingesteld (STELSELREGISTER_URL)")

        val jws = try {
            stelselregister.stelseldocument()
        } catch (e: WebApplicationException) {
            throw bronfout(Foutcode.KETEN_FOUT, "antwoordde met ${e.response.status}", e)
        } catch (e: ProcessingException) {
            throw bronfout(Foutcode.KETEN_FOUT, "was niet bereikbaar", e)
        } catch (e: RuntimeException) {
            throw duidKapotAntwoord(e)?.let { bronfout(Foutcode.KETEN_FOUT, it, e) } ?: e
        } ?: throw bronfout(Foutcode.KETEN_FOUT, "gaf een leeg antwoord")

        val gelezen = lezer.lees(jws, klok.instant())

        // NIET_GETOETST is een instelling, geen gebeurtenis; die meldt de start al.
        if (gelezen.uitkomst is Stelseldocumentlezer.Uitkomst.Ongeldig) {
            log.warnf("Stelseldocument niet geldig: %s", gelezen.uitkomst.reden)
        }

        return gelezen
    }

    private fun bronfout(code: Foutcode, wat: String, oorzaak: Exception? = null): FbsFoutException {
        log.warnf("Het stelselregister %s%s", wat, oorzaak?.let { ": ${it.javaClass.simpleName}" }.orEmpty())

        return FbsFoutException(code, Response.Status.BAD_GATEWAY, "Het stelselregister $wat", oorzaak)
    }
}

internal fun Stelseldocumentlezer.Uitkomst.alsVerificatie(): Verificatie = when (this) {
    Stelseldocumentlezer.Uitkomst.Geldig -> Verificatie(Verificatie.StatusEnum.GELDIG)
    is Stelseldocumentlezer.Uitkomst.Ongeldig -> Verificatie(Verificatie.StatusEnum.ONGELDIG).reden(reden)
    is Stelseldocumentlezer.Uitkomst.NietGetoetst -> Verificatie(Verificatie.StatusEnum.NIET_GETOETST).reden(reden)
}

internal fun Stelseldocumentlezer.Inhoud.alsDocumentgegevens() =
    Documentgegevens(uitgever, omgeving, versie, uitgegevenOp, geldigTot)
