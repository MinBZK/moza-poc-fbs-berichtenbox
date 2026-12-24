package nl.rijksoverheid.moz.fbs.beheerconsole.aanleveren

import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.oidc.AccessTokenCredential
import io.quarkus.security.identity.SecurityIdentity
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.AanleveringenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Aanlevering
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.AanleveringRequest
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.MagazijnClient
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnlezer
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnverbinding
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.jboss.logging.Logger

/**
 * Levert met de hand een bericht aan bij het eigen magazijn, dat zelf controleert wie het vraagt en of het bericht
 * klopt. Weigert het magazijn, dan gaat zijn reden door naar het scherm; het portaal bewaart en logt niets van de
 * inhoud.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.BEHEERDER)
class AanleveringenResource(
    @param:RestClient private val magazijn: Aanleverclient,
    private val verbinding: Magazijnverbinding,
    private val identiteit: SecurityIdentity,
    private val json: ObjectMapper,
) : AanleveringenApi {

    private val log = Logger.getLogger(AanleveringenResource::class.java)

    private val bron = Bronlezer("Het magazijn", "Antwoord op de aanlevering", Magazijnlezer.BEIDE_TOKENS)

    // De header is al getoetst door Herkomstcontrole.
    override fun postAanlevering(xBeheerportaal: String, aanleveringRequest: AanleveringRequest): Aanlevering {
        if (!verbinding.ingericht) throw bron.configuratiefout("is niet ingesteld (${MagazijnClient.ADRES})")

        val beheerder = identiteit.getCredential(AccessTokenCredential::class.java)?.token

        val aangeleverd = bron.lees(::weigering) { magazijn.leverAan(verbinding.autorisatie, beheerder, aanleveringRequest) }

        return Aanlevering(bron.verplicht(aangeleverd.berichtId), bron.verplicht(aangeleverd.publicatietijdstip))
    }

    /** De fouten waarna zeker is dat het magazijn niets aannam; `null` voor elke andere. */
    private fun weigering(fout: WebApplicationException): FbsFoutException? {
        val probleem = runCatching { json.readTree(fout.response.readEntity(String::class.java)) }.getOrNull()
        val nummer = probleem?.path("instance")?.textValue()?.takeIf(FOUTNUMMER::matches) ?: "onbekend"

        log.infof("Antwoord van het magazijn op een aanlevering: HTTP %d, foutnummer %s", fout.response.status, nummer)

        val (code, status) = when (fout.response.status) {
            BAD_REQUEST -> Foutcode.ONGELDIG_VERZOEK to Response.Status.BAD_REQUEST
            CONFLICT -> Foutcode.CONFLICT to Response.Status.CONFLICT
            TE_GROOT -> Foutcode.ONGELDIG_VERZOEK to Response.Status.REQUEST_ENTITY_TOO_LARGE
            NIET_BESCHIKBAAR -> Foutcode.TIJDELIJK_NIET_BESCHIKBAAR to Response.Status.SERVICE_UNAVAILABLE
            else -> return null
        }

        // Alleen een antwoord van het magazijn zelf: een proxy ertussen kent geen reden, en van zijn 503 is niet
        // zeker dat er niets is aangenomen.
        val reden = probleem?.takeIf { it.path("type").asText() == code.uri.toString() }?.path("detail")?.textValue() ?: return null

        return FbsFoutException(code, status, reden)
    }

    private companion object {
        /** Alleen deze vorm gaat naar de log: elke andere waarde kan tekst van het magazijn zijn. */
        val FOUTNUMMER = Regex("urn:uuid:[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

        const val BAD_REQUEST = 400
        const val CONFLICT = 409
        const val TE_GROOT = 413
        const val NIET_BESCHIKBAAR = 503
    }
}
