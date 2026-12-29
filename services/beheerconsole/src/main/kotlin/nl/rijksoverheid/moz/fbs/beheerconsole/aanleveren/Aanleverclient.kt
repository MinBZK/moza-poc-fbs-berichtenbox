package nl.rijksoverheid.moz.fbs.beheerconsole.aanleveren

import jakarta.ws.rs.Consumes
import jakarta.ws.rs.HeaderParam
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.core.HttpHeaders
import jakarta.ws.rs.core.MediaType
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.AanleveringRequest
import nl.rijksoverheid.moz.fbs.common.StilstandClientOpties
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient
import java.time.Instant
import java.util.UUID

/**
 * Het aanleveren bij het magazijn, op dezelfde beheerpoort als `MagazijnClient`. Een eigen client om de
 * langere wachttijd: het magazijn vraagt eerst de Profiel-service om toestemming, en wie te vroeg opgeeft, weet
 * niet of het bericht er staat.
 */
@RegisterRestClient(configKey = Aanleverclient.CONFIG)
@RegisterProvider(AanleverclientOpties::class)
@Path("/q/beheerportaal/v1")
interface Aanleverclient {

    /**
     * [beheerder] is het access token van wie er ingelogd is. Het resultaat is `null` als het magazijn een lege
     * body of een JSON-`null` stuurt.
     */
    @POST
    @Path("/aanleveringen")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    fun leverAan(
        @HeaderParam(HttpHeaders.AUTHORIZATION) autorisatie: String?,
        @HeaderParam("X-Beheerder-Token") beheerder: String?,
        verzoek: AanleveringRequest,
    ): Magazijnaanlevering?

    companion object {
        const val CONFIG = "magazijn-aanlevering"
    }
}

/** Nullable, zodat een onvolledig antwoord herkend wordt. */
data class Magazijnaanlevering(val berichtId: UUID?, val publicatietijdstip: Instant?)

class AanleverclientOpties : StilstandClientOpties("quarkus.rest-client.${Aanleverclient.CONFIG}.read-timeout")
