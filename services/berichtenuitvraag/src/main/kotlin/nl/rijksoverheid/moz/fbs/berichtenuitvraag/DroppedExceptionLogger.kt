package nl.rijksoverheid.moz.fbs.berichtenuitvraag

import io.quarkus.runtime.StartupEvent
import io.smallrye.mutiny.infrastructure.Infrastructure
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger

/**
 * Logt een fout waar in een Mutiny-keten niemand meer op wacht, zonder zijn melding. Geldt voor de
 * hele dienst. Het gebeurt bijvoorbeeld als een magazijn pas na de timeout van de bevraging een
 * onleesbaar antwoord geeft. De handler die Quarkus hiervoor zet, logt de fout zelf, en de melding
 * van Jackson citeert dan het antwoord.
 */
@ApplicationScoped
class DroppedExceptionLogger {

    private val log = Logger.getLogger(DroppedExceptionLogger::class.java)

    fun registreer(@Observes start: StartupEvent) {
        Infrastructure.setDroppedExceptionHandler { fout ->
            log.errorf(Foutspoor.van(fout), "Fout nadat er niemand meer op het resultaat wachtte")
        }
    }
}
