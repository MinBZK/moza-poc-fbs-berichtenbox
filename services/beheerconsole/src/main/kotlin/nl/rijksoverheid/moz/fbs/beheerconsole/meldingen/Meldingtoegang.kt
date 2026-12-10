package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.security.MessageDigest
import java.util.Optional

/**
 * Wie meldingen mag sturen: alleen wie het bearer-token uit `MELDINGEN_TOKEN` meestuurt, dus
 * Alertmanager. Wie meldingen kan plaatsen, kan een beheerder op het verkeerde been zetten.
 *
 * Zonder token is het pad alleen in dev en test open; elders weigert het alles, zodat een vergeten
 * geheim geen open endpoint oplevert.
 */
@ApplicationScoped
class Meldingtoegang(
    @ConfigProperty(name = "beheerconsole.meldingen.token") token: Optional<String>,
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
) {

    private val geheim = token.orElse(null)?.trim()?.takeIf(String::isNotEmpty)

    fun toegestaan(authorization: String?): Boolean = toegestaan(geheim, authorization, profiel)

    fun meldBijStart(@Observes start: StartupEvent) {
        if (geheim == null && profiel !in PROFIELEN_ZONDER_TOKEN) {
            log.warnf(
                "%s: geen MELDINGEN_TOKEN in profiel '%s'; de console weigert elke melding tot het token er is",
                TOKEN_ONTBREEKT,
                profiel,
            )
        }
    }

    companion object {
        /** Alert-token in de log als de console buiten dev/test geen token heeft. */
        const val TOKEN_ONTBREEKT = "MELDINGEN_ZONDER_TOKEN"

        val PROFIELEN_ZONDER_TOKEN = setOf("dev", "test")

        private const val SCHEMA = "Bearer "

        private val log = Logger.getLogger(Meldingtoegang::class.java)

        fun toegestaan(geheim: String?, authorization: String?, profiel: String): Boolean {
            if (geheim == null) return profiel in PROFIELEN_ZONDER_TOKEN

            if (authorization == null || authorization.length <= SCHEMA.length) return false

            if (!authorization.regionMatches(0, SCHEMA, 0, SCHEMA.length, ignoreCase = true)) return false

            // Constante tijd: een vergelijking die bij het eerste verschil stopt, verraadt via de
            // looptijd hoeveel tekens van een gok kloppen.
            return MessageDigest.isEqual(authorization.substring(SCHEMA.length).toByteArray(), geheim.toByteArray())
        }
    }
}
