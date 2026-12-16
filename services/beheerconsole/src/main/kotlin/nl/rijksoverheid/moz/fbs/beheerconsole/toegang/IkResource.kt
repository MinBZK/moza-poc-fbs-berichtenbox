package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.security.Authenticated
import io.quarkus.security.identity.SecurityIdentity
import nl.rijksoverheid.moz.fbs.beheerconsole.api.IkApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Ik

/** Ook zonder rol: de schermen moeten kunnen zeggen dat er geen toegang is, en voor wie. */
@Authenticated
class IkResource(private val identiteit: SecurityIdentity) : IkApi {

    override fun getIk(): Ik =
        Ik(identiteit.principal.name, Rol.ALLE.filter(identiteit::hasRole).map(Ik.RollenEnum::fromValue).toSet())
}
