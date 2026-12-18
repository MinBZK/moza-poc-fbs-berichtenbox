package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.security.ForbiddenException
import io.quarkus.security.identity.SecurityIdentity
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.core.UriInfo
import jakarta.ws.rs.ext.ExceptionMapper
import jakarta.ws.rs.ext.Provider
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.exception.ProblemExceptionMapper
import org.eclipse.microprofile.jwt.JsonWebToken
import org.jboss.logging.Logger

/**
 * Een geweigerde rol als problem+json, zoals elke andere fout van de API; zonder deze mapper geeft
 * Quarkus een lege 403. De log noemt pad, rollen en de pseudonieme `sub` van Keycloak, geen naam of
 * e-mail: zo is een weigering aan een account te koppelen (in Keycloak), zonder die gegevens in de
 * log van de dienst.
 */
@Provider
class GeenToegangMapper(private val identiteit: SecurityIdentity) : ExceptionMapper<ForbiddenException> {

    @field:Context
    @JvmField
    var uriInfo: UriInfo? = null

    override fun toResponse(exception: ForbiddenException): Response {
        val sub = (identiteit.principal as? JsonWebToken)?.subject

        log.infof("Geen toegang tot %s met rollen %s (sub %s)", uriInfo?.path, identiteit.roles.sorted(), sub)

        return ProblemExceptionMapper().toResponse(FbsFoutException(Foutcode.GEEN_TOEGANG, Response.Status.FORBIDDEN, GEEN_ROL))
    }

    private companion object {
        const val GEEN_ROL = "Je hebt in dit portaal niet de rol die hiervoor nodig is."

        val log: Logger = Logger.getLogger(GeenToegangMapper::class.java)
    }
}
