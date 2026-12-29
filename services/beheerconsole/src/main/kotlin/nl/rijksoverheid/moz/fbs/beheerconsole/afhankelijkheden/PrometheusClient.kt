package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.MediaType
import nl.rijksoverheid.moz.fbs.common.StilstandClientOpties
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient

/** De HTTP-API van Prometheus, alleen voor de stand van nu. */
@RegisterRestClient(configKey = PrometheusClient.CONFIG)
@RegisterProvider(PrometheusclientOpties::class)
@Path("/api/v1/query")
interface PrometheusClient {

    /** `null` als er een lege body of een JSON-`null` komt. */
    @GET
    @Produces(MediaType.APPLICATION_JSON)
    fun vraag(@QueryParam("query") query: String): Prometheusantwoord?

    companion object {
        const val CONFIG = "prometheus"
    }
}

/** Elk veld is nullable, zodat een onvolledig antwoord opvalt in plaats van als "geen reeksen" te lezen. */
data class Prometheusantwoord(val status: String?, val warnings: List<String?>?, val data: Prometheusdata?)

data class Prometheusdata(val resultType: String?, val result: List<Prometheusreeks?>?)

/** [metric] zijn de labels; [value] is het tijdstip en de waarde, die laatste als tekst. */
data class Prometheusreeks(val metric: Map<String, String>?, val value: List<String?>?) {

    /** `null` als er geen eindig getal van nul of meer staat; iets anders meet het magazijn niet. */
    fun getal(): Double? = value?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }
}

class PrometheusclientOpties : StilstandClientOpties("quarkus.rest-client.${PrometheusClient.CONFIG}.read-timeout")
