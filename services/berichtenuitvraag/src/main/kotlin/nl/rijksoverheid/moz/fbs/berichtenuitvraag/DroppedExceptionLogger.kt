package nl.rijksoverheid.moz.fbs.berichtenuitvraag

import com.fasterxml.jackson.core.JsonProcessingException
import io.quarkus.runtime.StartupEvent
import io.smallrye.mutiny.CompositeException
import io.smallrye.mutiny.infrastructure.Infrastructure
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.common.exception.isKapotAntwoord
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import java.io.IOException
import java.util.concurrent.TimeoutException

/**
 * Logt een fout waar in een Mutiny-keten niemand meer op wacht, zonder zijn melding. Geldt voor de
 * hele dienst. Het gebeurt bijvoorbeeld als een magazijn pas na de timeout van de bevraging een
 * onleesbaar antwoord geeft. De handler die Quarkus hiervoor zet, logt de fout zelf, en de melding
 * van Jackson citeert dan het antwoord.
 *
 * Een storing bij een ander staat op WARN: wie wachtte, kreeg al een timeout, en ERROR zou op een eigen fout wijzen.
 */
@ApplicationScoped
class DroppedExceptionLogger {

    private val log = Logger.getLogger(DroppedExceptionLogger::class.java)

    fun registreer(@Observes start: StartupEvent) {
        Infrastructure.setDroppedExceptionHandler { fout ->
            val niveau = if (isStoringElders(fout)) Logger.Level.WARN else Logger.Level.ERROR

            log.logf(niveau, Foutspoor.van(fout), "Fout nadat er niemand meer op het resultaat wachtte")
        }
    }

    // Gooit een eigen handler zelf een fout, dan bundelt Mutiny die met de oorspronkelijke, en alleen de eerste is de cause.
    private fun isStoringElders(fout: Throwable): Boolean =
        if (fout is CompositeException) fout.causes.all(::isStoringInKeten) else isStoringInKeten(fout)

    private fun isStoringInKeten(fout: Throwable): Boolean =
        generateSequence(fout) { it.cause }.take(MAX_OORZAKEN).any { oorzaak ->
            when (oorzaak) {
                // Een onleesbaar antwoord is bij Jackson ook een IOException, maar wijst op een contractfout.
                is JsonProcessingException -> false
                is TimeoutException, is IOException -> true
                is WebApplicationException -> oorzaak.response.status in SERVERFOUTEN
                // Zonder cause: een antwoord met een ander of geen mediatype.
                is ProcessingException -> oorzaak.cause == null
                else -> isKapotAntwoord(oorzaak)
            }
        }

    private companion object {
        /** Een keten van oorzaken kan in zichzelf teruglopen. */
        const val MAX_OORZAKEN = 10

        val SERVERFOUTEN = 500..599
    }
}
