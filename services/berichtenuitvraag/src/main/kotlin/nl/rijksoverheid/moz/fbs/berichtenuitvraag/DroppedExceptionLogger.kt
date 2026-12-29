package nl.rijksoverheid.moz.fbs.berichtenuitvraag

import com.fasterxml.jackson.core.JsonProcessingException
import io.quarkus.runtime.StartupEvent
import io.smallrye.mutiny.infrastructure.Infrastructure
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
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
 * Een netwerkfout staat op WARN: het magazijn is dan al als timeout gemeld, en ERROR zou op een eigen fout wijzen.
 */
@ApplicationScoped
class DroppedExceptionLogger {

    private val log = Logger.getLogger(DroppedExceptionLogger::class.java)

    fun registreer(@Observes start: StartupEvent) {
        Infrastructure.setDroppedExceptionHandler { fout ->
            val niveau = if (isNetwerkfout(fout)) Logger.Level.WARN else Logger.Level.ERROR

            log.logf(niveau, Foutspoor.van(fout), "Fout nadat er niemand meer op het resultaat wachtte")
        }
    }

    private fun isNetwerkfout(fout: Throwable): Boolean =
        generateSequence(fout) { it.cause }.take(MAX_OORZAKEN).any {
            // Ook een onleesbaar antwoord is bij Jackson een IOException.
            it is TimeoutException || (it is IOException && it !is JsonProcessingException) || isKapotAntwoord(it)
        }

    private companion object {
        /** Een keten van oorzaken kan in zichzelf teruglopen. */
        const val MAX_OORZAKEN = 10
    }
}
