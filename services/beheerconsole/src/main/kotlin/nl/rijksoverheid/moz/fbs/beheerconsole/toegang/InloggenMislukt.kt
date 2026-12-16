package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.security.AuthenticationRedirectException
import io.quarkus.security.spi.runtime.AuthenticationFailureEvent
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import org.jose4j.jwt.consumer.InvalidJwtException

/**
 * Meldt een mislukte inlog zonder de claims. De meldingen van quarkus-oidc zelf staan uit, omdat ze
 * het hele token citeren (naam, e-mail). Wat overblijft zegt toch waaróm: de foutcodes van jose4j
 * (verlopen, verkeerde audience, onbekende sleutel), of de OAuth-foutcode waarmee Keycloak terugkwam.
 */
@ApplicationScoped
class InloggenMislukt {

    fun meld(@Observes gebeurtenis: AuthenticationFailureEvent) {
        val fout = gebeurtenis.authenticationFailure

        // quarkus-oidc stuurt door met deze exceptie: naar Keycloak, terug na een geslaagde login, na
        // het uitloggen. Dat is het gewone verloop, geen mislukking.
        if (fout is AuthenticationRedirectException) return

        val verzoek = gebeurtenis.eventProperties[RoutingContext::class.java.name] as? RoutingContext

        log.warnf(
            Foutspoor.van(fout),
            "Inloggen mislukt; foutcodes van de tokencontrole: %s, foutcode van Keycloak: %s",
            foutcodes(fout),
            oauthFoutcode(verzoek?.request()?.getParam("error")),
        )
    }

    companion object {
        private val log: Logger = Logger.getLogger(InloggenMislukt::class.java)

        /** Een OAuth-foutcode is een vaste term (`access_denied`); vrije tekst komt de log niet in. */
        private val OAUTH_FOUTCODE = Regex("[a-z_]{1,64}")

        fun foutcodes(fout: Throwable): List<Int> =
            generateSequence(fout) { it.cause }.filterIsInstance<InvalidJwtException>().firstOrNull()
                ?.errorDetails?.map { it.errorCode }.orEmpty()

        fun oauthFoutcode(waarde: String?): String? = waarde?.takeIf { OAUTH_FOUTCODE.matches(it) }
    }
}
