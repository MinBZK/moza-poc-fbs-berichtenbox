package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.security.identity.AuthenticationRequestContext
import io.quarkus.security.identity.SecurityIdentity
import io.quarkus.security.identity.SecurityIdentityAugmentor
import io.quarkus.security.runtime.QuarkusSecurityIdentity
import io.smallrye.mutiny.Uni
import jakarta.enterprise.context.ApplicationScoped
import org.jboss.logging.Logger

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

        val rollen = vertaal(identity.roles, voorvoegsel.waarde)

        // Een rol die op een portaalrol lijkt maar niet geldt (tikfout, ander magazijn, client-rol),
        // valt stil weg; deze regel maakt na te gaan waarom iemand geen toegang krijgt. Rolnamen zijn
        // geen persoonsgegevens.
        if (rollen.isEmpty() && identity.roles.any { it.startsWith(STELSEL) || it.startsWith(MAGAZIJN) }) {
            log.infof("Geen rol voor dit portaal (%s*) in %s", voorvoegsel.waarde, identity.roles.sorted())
        }

        // Een nieuwe identiteit en niet builder(identity): die zou de rollen uit het token houden, en
        // dan opent een rol die in Keycloak kaal "beheerder" heet @RolesAllowed(Rol.BEHEERDER).
        val vertaald = QuarkusSecurityIdentity.builder()
            .setPrincipal(identity.principal)
            .addCredentials(identity.credentials)
            .addAttributes(identity.attributes)
            .addRoles(rollen)
            .build()

        return Uni.createFrom().item(vertaald)
    }

    companion object {
        private const val STELSEL = "stelsel-"

        private const val MAGAZIJN = "magazijn-"

        private val log: Logger = Logger.getLogger(Rolvertaling::class.java)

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
