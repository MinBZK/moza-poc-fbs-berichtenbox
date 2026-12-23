package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.ws.rs.GET
import jakarta.ws.rs.HeaderParam
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.HttpHeaders
import jakarta.ws.rs.core.MediaType
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient

/**
 * De contracten van de FSC-manager naast het magazijn, gelezen via het alleen-lezen doorgeefluik
 * (`beheer/contracten-doorgeefluik`). Het portaal heeft bewust geen certificaat voor de manager: daarmee
 * zou het ook contracten kunnen tekenen en intrekken. De velden zijn die van OpenFSC v2.5.2.
 */
@RegisterRestClient(configKey = ContractenClient.CONFIG)
@Path("/v1/contracts")
interface ContractenClient {

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    fun contracten(
        @HeaderParam(HttpHeaders.AUTHORIZATION) autorisatie: String?,
        @QueryParam("limit") maximum: Int,
    ): FscContracten?

    companion object {
        const val CONFIG = "contracten-doorgeefluik"
    }
}

data class FscContracten(val contracts: List<FscContract?>?)

data class FscContract(val content: FscInhoud?, val peers: List<String>?, val state: String?, val signatures: FscHandtekeningen?)

data class FscInhoud(val validity: FscGeldigheid?, val grants: List<FscGrant?>?)

/** In seconden sinds 1970. */
data class FscGeldigheid(@param:JsonProperty("not_before") val vanaf: Long?, @param:JsonProperty("not_after") val tot: Long?)

/** [directory] staat bij een publicatie, [outway] bij een verbinding. */
data class FscGrant(val type: String?, val service: FscDienst?, val directory: FscPeer?, val outway: FscPeer?)

data class FscDienst(val name: String?, @param:JsonProperty("peer_id") val peerId: String?)

data class FscPeer(@param:JsonProperty("peer_id") val peerId: String?)

/** Per handtekening de peer-id met wie hem zette. */
data class FscHandtekeningen(
    val accept: Map<String, FscHandtekening>?,
    val reject: Map<String, FscHandtekening>?,
    val revoke: Map<String, FscHandtekening>?,
)

data class FscHandtekening(val peer: FscNaam?)

data class FscNaam(val name: String?)
