package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.security.ForbiddenException
import io.quarkus.security.UnauthorizedException
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.ext.ExceptionMapper
import jakarta.ws.rs.ext.Provider
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.exception.ProblemExceptionMapper

/**
 * Een geweigerde rol als problem+json, zoals elke andere fout van de API. Zonder deze mapper geeft
 * Quarkus een lege 403.
 */
@Provider
class GeenToegangMapper : ExceptionMapper<ForbiddenException> {
    override fun toResponse(exception: ForbiddenException): Response =
        ProblemExceptionMapper().toResponse(FbsFoutException(Foutcode.GEEN_TOEGANG, Response.Status.FORBIDDEN, GEEN_ROL))

    private companion object {
        const val GEEN_ROL = "Je hebt in dit portaal niet de rol die hiervoor nodig is."
    }
}

/**
 * Een verzoek zonder sessie op een pad dat er een vraagt. In het portaal stuurt de OIDC-flow zo'n
 * verzoek door naar Keycloak; deze mapper geldt waar dat niet gebeurt, zoals bij een bearer-token.
 */
@Provider
class NietIngelogdMapper : ExceptionMapper<UnauthorizedException> {
    override fun toResponse(exception: UnauthorizedException): Response =
        ProblemExceptionMapper().toResponse(FbsFoutException(Foutcode.SESSIE_ONGELDIG, Response.Status.UNAUTHORIZED, NIET_INGELOGD))

    private companion object {
        const val NIET_INGELOGD = "Log eerst in."
    }
}
