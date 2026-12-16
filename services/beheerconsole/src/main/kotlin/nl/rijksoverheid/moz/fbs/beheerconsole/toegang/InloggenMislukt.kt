package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.security.spi.runtime.AuthenticationFailureEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import org.jose4j.jwt.consumer.InvalidJwtException

/**
 * Meldt een mislukte tokencontrole zonder de claims. De meldingen van quarkus-oidc zelf staan uit,
 * omdat ze het hele token citeren (naam, e-mail). De foutcodes van jose4j zeggen wel waaróm: verlopen,
 * verkeerde audience, onbekende sleutel.
 */
@ApplicationScoped
class InloggenMislukt {

    fun meld(@Observes gebeurtenis: AuthenticationFailureEvent) {
        val fout = gebeurtenis.authenticationFailure

        log.warnf(Foutspoor.van(fout), "Inloggen mislukt; foutcodes van de tokencontrole: %s", foutcodes(fout))
    }

    companion object {
        private val log: Logger = Logger.getLogger(InloggenMislukt::class.java)

        fun foutcodes(fout: Throwable): List<Int> =
            generateSequence(fout) { it.cause }.filterIsInstance<InvalidJwtException>().firstOrNull()
                ?.errorDetails?.map { it.errorCode }.orEmpty()
    }
}
