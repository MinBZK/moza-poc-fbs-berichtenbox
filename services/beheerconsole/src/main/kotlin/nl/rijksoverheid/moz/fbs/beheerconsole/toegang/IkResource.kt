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

        // Alleen wie hier geen rol heeft: rollen voor een ander portaal naast een geldige zijn normaal.
        // Hier en niet in Rolvertaling: die draait bij elk verzoek, /ik één keer per paginalading.
        // Rolnamen zijn geen persoonsgegevens.
        if (afgewezen.isNotEmpty() && Rol.ALLE.none(identiteit::hasRole)) {
            log.infof("Rollen die in dit portaal niet gelden: %s; hier gelden %s*", afgewezen.sorted(), voorvoegsel.waarde)
        }

        return Ik(identiteit.principal.name, Rol.ALLE.filter(identiteit::hasRole).map(Ik.RollenEnum::fromValue).toSet())
    }

    private companion object {
        val log: Logger = Logger.getLogger(IkResource::class.java)
    }
}
