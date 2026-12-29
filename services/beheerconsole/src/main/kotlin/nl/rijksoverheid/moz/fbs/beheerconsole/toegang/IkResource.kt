package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.security.Authenticated
import io.quarkus.security.identity.SecurityIdentity
import nl.rijksoverheid.moz.fbs.beheerconsole.api.IkApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Ik
import org.jboss.logging.Logger

/** Ook zonder rol: de schermen moeten kunnen zeggen dat er geen toegang is, en voor wie. */
@Authenticated
class IkResource(private val identiteit: SecurityIdentity, private val voorvoegsel: Rolvoorvoegsel) : IkApi {

    override fun getIk(): Ik {
        val afgewezen = identiteit.getAttribute<Set<String>>(Rolvertaling.AFGEWEZEN).orEmpty()
        val rollen = Rol.ALLE.filter(identiteit::hasRole)

        // Een rol met het voorvoegsel van dit portaal die hier niet bestaat, is een tikfout en kost
        // toegang: altijd melden. Rollen voor een ander portaal naast een geldige zijn normaal.
        // Hier en niet in Rolvertaling: die draait bij elk verzoek, /ik één keer per paginalading.
        // Rolnamen zijn geen persoonsgegevens.
        val teMelden = if (rollen.isEmpty()) afgewezen else afgewezen.filter { it.startsWith(voorvoegsel.waarde, ignoreCase = true) }

        if (teMelden.isNotEmpty()) {
            log.infof("Rollen die in dit portaal niet gelden: %s; hier gelden %s*", teMelden.sorted(), voorvoegsel.waarde)
        }

        return Ik(identiteit.principal.name, rollen.map(Ik.RollenEnum::fromValue).toSet()).oin(voorvoegsel.oin)
    }

    private companion object {
        val log: Logger = Logger.getLogger(IkResource::class.java)
    }
}
