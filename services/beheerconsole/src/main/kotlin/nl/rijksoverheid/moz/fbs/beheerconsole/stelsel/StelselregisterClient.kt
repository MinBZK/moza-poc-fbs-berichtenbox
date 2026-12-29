package nl.rijksoverheid.moz.fbs.beheerconsole.stelsel

import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import nl.rijksoverheid.moz.fbs.common.StilstandClientOpties
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient

/** Het publieke stelseldocument van het stelselregister; het adres staat in `quarkus.rest-client.stelselregister.url`. */
@RegisterRestClient(configKey = "stelselregister")
@RegisterProvider(StelselregisterclientOpties::class)
@Path("/api/v1")
interface StelselregisterClient {

    /** `null` als het stelselregister een lege body stuurt. */
    @GET
    @Path("/stelseldocument")
    @Produces("application/jose")
    fun stelseldocument(): String?
}

class StelselregisterclientOpties : StilstandClientOpties("quarkus.rest-client.stelselregister.read-timeout")
