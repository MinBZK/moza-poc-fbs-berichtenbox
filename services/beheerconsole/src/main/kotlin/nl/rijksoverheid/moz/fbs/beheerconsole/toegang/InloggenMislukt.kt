package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.oidc.OIDCException
import io.quarkus.security.AuthenticationCompletionException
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
 * (verlopen, verkeerde audience, onbekende sleutel), de OAuth-foutcode waarmee Keycloak terugkwam, en
 * het type van de oorzaak.
 */
@ApplicationScoped
class InloggenMislukt {

    fun meld(@Observes gebeurtenis: AuthenticationFailureEvent) {
        val fout = gebeurtenis.authenticationFailure

        // quarkus-oidc stuurt door met deze exceptie: naar Keycloak, terug na een geslaagde login, na
        // het uitloggen. Dat is het gewone verloop, geen mislukking. Zet iemand `error-path` of
        // `session-expired-path`, dan wordt ook een mislukking een doorverwijzing, en valt ze hier weg.
        if (fout is AuthenticationRedirectException) return

        val oorzaak = generateSequence(fout) { it.cause }.last().javaClass.simpleName

        when {
            // Alleen bij de terugkeer van Keycloak hoort `error` bij Keycloak; quarkus-oidc heeft de
            // state dan al getoetst. Bij elk ander verzoek kan de aanroeper hem zelf meegeven.
            fout is AuthenticationCompletionException -> {
                val verzoek = gebeurtenis.eventProperties[RoutingContext::class.java.name] as? RoutingContext

                log.warnf(
                    "Inloggen mislukt bij de terugkeer van Keycloak; foutcode van Keycloak: %s, foutcodes van de tokencontrole: %s, oorzaak: %s",
                    oauthFoutcode(verzoek?.request()?.getParam("error")),
                    foutcodes(fout),
                    oorzaak,
                )
            }

            // Het verversen faalt als de sessie in Keycloak al afliep: het gewone einde van een sessie.
            generateSequence(fout) { it.cause }.any { it is OIDCException } ->
                log.infof("Sessie niet verlengd, Keycloak weigerde het verversen; de gebruiker logt opnieuw in (oorzaak: %s)", oorzaak)

            else -> log.warnf("Inloggen mislukt; foutcodes van de tokencontrole: %s, oorzaak: %s", foutcodes(fout), oorzaak)
        }

        // Het spoor alleen op DEBUG: een onzin-sessiecookie levert zonder inloggen een melding per verzoek.
        log.debug("Spoor van de mislukte inlog", Foutspoor.van(fout))
    }

    companion object {
        private val log: Logger = Logger.getLogger(InloggenMislukt::class.java)

        /** De foutcodes van RFC 6749 §4.1.2.1 en OIDC Core §3.1.2.6; een andere waarde komt de log niet in. */
        private val OAUTH_FOUTCODES = setOf(
            "invalid_request", "unauthorized_client", "access_denied", "unsupported_response_type", "invalid_scope",
            "server_error", "temporarily_unavailable", "interaction_required", "login_required",
            "account_selection_required", "consent_required", "invalid_request_uri", "invalid_request_object",
            "request_not_supported", "request_uri_not_supported", "registration_not_supported",
        )

        fun foutcodes(fout: Throwable): List<Int> =
            generateSequence(fout) { it.cause }.filterIsInstance<InvalidJwtException>().firstOrNull()
                ?.errorDetails?.map { it.errorCode }.orEmpty()

        fun oauthFoutcode(waarde: String?): String = when (waarde) {
            null -> "geen"
            in OAUTH_FOUTCODES -> waarde
            else -> "onbekend"
        }
    }
}
