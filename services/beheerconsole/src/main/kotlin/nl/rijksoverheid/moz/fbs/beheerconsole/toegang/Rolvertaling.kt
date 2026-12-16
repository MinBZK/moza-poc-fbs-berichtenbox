package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.security.identity.AuthenticationRequestContext
import io.quarkus.security.identity.SecurityIdentity
import io.quarkus.security.identity.SecurityIdentityAugmentor
import io.quarkus.security.runtime.QuarkusSecurityIdentity
import io.smallrye.mutiny.Uni
import jakarta.enterprise.context.ApplicationScoped

/**
 * Vertaalt de rollen uit het token naar de [Rol]len van dit portaal. Alleen rollen met het
 * voorvoegsel van dit portaal tellen ([Rolvoorvoegsel]); elke andere rol valt weg, ook een rol van
 * een ander magazijn in dezelfde realm. Zo kan `@RolesAllowed` nooit op een rol van buiten dit
 * portaal slagen.
 */
@ApplicationScoped
class Rolvertaling(private val voorvoegsel: Rolvoorvoegsel) : SecurityIdentityAugmentor {

    override fun augment(identity: SecurityIdentity, context: AuthenticationRequestContext): Uni<SecurityIdentity> {
        if (identity.isAnonymous) return Uni.createFrom().item(identity)

        val vertaald = QuarkusSecurityIdentity.builder()
            .setPrincipal(identity.principal)
            .addCredentials(identity.credentials)
            .addAttributes(identity.attributes)
            .addRoles(vertaal(identity.roles, voorvoegsel.waarde))
            .build()

        return Uni.createFrom().item(vertaald)
    }

    companion object {
        fun vertaal(rollenUitToken: Set<String>, voorvoegsel: String): Set<String> {
            val eigen = rollenUitToken
                .filter { it.startsWith(voorvoegsel) }
                .map { it.removePrefix(voorvoegsel) }
                .filter { it in Rol.ALLE }
                .toSet()

            return if (Rol.BEHEERDER in eigen) eigen + Rol.MEEKIJKER else eigen
        }
    }
}
