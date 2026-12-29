package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.MediaType
import nl.rijksoverheid.moz.fbs.common.StilstandClientOpties
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient

/**
 * De contracten bij de FSC-manager van het magazijn, over mTLS. Alleen lezen: het certificaat van het portaal
 * mag bij de manager ook contracten tekenen en intrekken, dus een methode die iets wijzigt hoort hier niet.
 * De velden zijn die van OpenFSC v2.5.2.
 */
@RegisterRestClient(configKey = ContractenClient.CONFIG)
@RegisterProvider(ContractenclientOpties::class)
@Path("/v1/contracts")
interface ContractenClient {

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    fun contracten(@QueryParam("limit") maximum: Int): FscContracten?

    companion object {
        const val CONFIG = "fsc-manager"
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

class ContractenclientOpties : StilstandClientOpties("quarkus.rest-client.${ContractenClient.CONFIG}.read-timeout")
