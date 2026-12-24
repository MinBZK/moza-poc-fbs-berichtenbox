package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import com.fasterxml.jackson.core.JsonProcessingException
import jakarta.enterprise.context.ApplicationScoped
import jakarta.validation.ConstraintViolationException
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekWriteException
import nl.mijnoverheidzakelijk.ldv.repository.SpanStorageException
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.CircuitBreakerOpenExceptionMapper
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.DbConstraintViolationExceptionMapper
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekMeting
import nl.rijksoverheid.moz.fbs.common.exception.ConstraintViolationExceptionMapper
import nl.rijksoverheid.moz.fbs.common.exception.DomainValidationExceptionMapper
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.exception.JsonProcessingExceptionMapper
import nl.rijksoverheid.moz.fbs.common.exception.Problem
import nl.rijksoverheid.moz.fbs.common.exception.UncaughtExceptionMapper
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceFoutException
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceFoutExceptionMapper
import nl.rijksoverheid.moz.fbs.common.profiel.ToestemmingGeweigerdException
import nl.rijksoverheid.moz.fbs.common.profiel.ToestemmingGeweigerdExceptionMapper
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException
import org.hibernate.exception.ConstraintViolationException as DbConstraintViolationException

/**
 * Het foutantwoord op een aanlevering via het portaal. De beheerpoort kent geen exception mappers; deze klasse
 * roept dezelfde aan als de Aanlever API, zodat reden, maskering en logregel gelijk zijn.
 *
 * Twee verschillen. Weigert de ontvanger berichten van deze organisatie, dan is dat hier een 409 en geen 403: een
 * 403 zegt op deze API dat de beheerder iets niet mag. En faalt de Profiel-service of het logboek, dan is dat een
 * 503: er is dan zeker niets opgeslagen, en dat weet de beheerder zo.
 */
@ApplicationScoped
class Aanleverfouten(private val circuitOpen: CircuitBreakerOpenExceptionMapper) {

    private val json = JsonProcessingExceptionMapper()
    private val veld = ConstraintViolationExceptionMapper()
    private val domein = DomainValidationExceptionMapper()
    private val toestemming = ToestemmingGeweigerdExceptionMapper()
    private val profiel = ProfielServiceFoutExceptionMapper()
    private val database = DbConstraintViolationExceptionMapper()
    private val overig = UncaughtExceptionMapper()

    /** Het antwoord, met een [Problem] als entity. */
    fun antwoord(fout: Exception): Response = when (fout) {
        is JsonProcessingException -> json.toResponse(fout)
        is ConstraintViolationException -> veld.toResponse(fout)
        is DomainValidationException -> domein.toResponse(fout)
        is ToestemmingGeweigerdException -> als(toestemming.toResponse(fout), Response.Status.CONFLICT, Foutcode.CONFLICT)
        is CircuitBreakerOpenException -> circuitOpen.toResponse(fout)
        is ProfielServiceFoutException -> profiel.toResponse(fout)
        is DbConstraintViolationException -> database.toResponse(fout)
        // Alleen de Profiel-service wordt vóór het opslaan aangeroepen, dus er is zeker niets opgeslagen.
        is WebApplicationException, is ProcessingException ->
            als(overig.toResponse(fout), Response.Status.SERVICE_UNAVAILABLE, Foutcode.TIJDELIJK_NIET_BESCHIKBAAR, TOESTEMMING_ONBEKEND)
        // De aanlevering schrijft de logregel vóór het opslaan.
        is LogboekWriteException, is SpanStorageException -> {
            LogboekMeting.geweigerd()
            als(overig.toResponse(fout), Response.Status.SERVICE_UNAVAILABLE, Foutcode.TIJDELIJK_NIET_BESCHIKBAAR, LOGBOEK_WEIGERT)
        }
        else -> overig.toResponse(fout)
    }

    private fun als(antwoord: Response, status: Response.Status, code: Foutcode, detail: String? = null): Response {
        val probleem = antwoord.entity as Problem

        return Response.status(status)
            .entity(
                Problem(
                    type = code.uri,
                    title = status.reasonPhrase,
                    status = status.statusCode,
                    detail = detail ?: probleem.detail,
                    instance = probleem.instance,
                ),
            )
            .build()
    }

    private companion object {
        const val TOESTEMMING_ONBEKEND = "De toestemmingscontrole kon niet uitgevoerd worden. Probeer het later opnieuw."
        const val LOGBOEK_WEIGERT = "De aanlevering kon niet in het logboek worden vastgelegd. Probeer het later opnieuw."
    }
}
