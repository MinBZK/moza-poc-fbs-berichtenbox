package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import jakarta.ws.rs.Consumes
import jakarta.ws.rs.GET
import jakarta.ws.rs.HeaderParam
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.Produces
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.HttpHeaders
import jakarta.ws.rs.core.MediaType
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.AfhandelenRequest
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.OpnieuwAanbiedenRequest
import nl.rijksoverheid.moz.fbs.common.StilstandClientOpties
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient
import java.time.Instant

/**
 * De beheerportaal-API van het magazijn, op zijn beheerpoort. Het contract is
 * `berichtenmagazijn-beheerportaal-api.yaml` in de module van het magazijn; `MagazijncontractTest`
 * houdt deze client daaraan.
 */
@RegisterRestClient(configKey = MagazijnClient.CONFIG)
@RegisterProvider(MagazijnclientOpties::class)
@Path("/q/beheerportaal/v1")
interface MagazijnClient {

    /** `null` als het magazijn een lege body of een JSON-`null` stuurt. */
    @GET
    @Path("/aanmeldingen")
    @Produces(MediaType.APPLICATION_JSON)
    fun aanmeldingen(
        @HeaderParam(HttpHeaders.AUTHORIZATION) autorisatie: String?,
        @QueryParam("status") status: String,
        @QueryParam("page") pagina: Int,
        @QueryParam("pageSize") paginagrootte: Int,
    ): Magazijnlijst?

    /** [beheerder] is het access token van wie er ingelogd is; `null` als het magazijn een lege body of een JSON-`null` stuurt. */
    @POST
    @Path("/aanmeldingen/_heraanbieden")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    fun biedOpnieuwAan(
        @HeaderParam(HttpHeaders.AUTHORIZATION) autorisatie: String?,
        @HeaderParam("X-Beheerder-Token") beheerder: String?,
        verzoek: OpnieuwAanbiedenRequest,
    ): MagazijnOpnieuwAangeboden?

    /** `null` als het magazijn een lege body of een JSON-`null` stuurt. */
    @GET
    @Path("/instellingen")
    @Produces(MediaType.APPLICATION_JSON)
    fun instellingen(@HeaderParam(HttpHeaders.AUTHORIZATION) autorisatie: String?): Magazijninstellingen?

    /** [beheerder] is het access token van wie er ingelogd is; `null` als het magazijn een lege body of een JSON-`null` stuurt. */
    @GET
    @Path("/handelingen")
    @Produces(MediaType.APPLICATION_JSON)
    fun handelingen(
        @HeaderParam(HttpHeaders.AUTHORIZATION) autorisatie: String?,
        @HeaderParam("X-Beheerder-Token") beheerder: String?,
        @QueryParam("page") pagina: Int,
        @QueryParam("pageSize") paginagrootte: Int,
    ): Magazijnhandelingen?

    /** `null` als het magazijn een lege body of een JSON-`null` stuurt. */
    @GET
    @Path("/logboekafwijkingen")
    @Produces(MediaType.APPLICATION_JSON)
    fun logboekafwijkingen(
        @HeaderParam(HttpHeaders.AUTHORIZATION) autorisatie: String?,
        @QueryParam("status") status: String,
        @QueryParam("page") pagina: Int,
        @QueryParam("pageSize") paginagrootte: Int,
    ): Magazijnafwijkingen?

    /** [beheerder] is het access token van wie er ingelogd is; `null` als het magazijn een lege body of een JSON-`null` stuurt. */
    @POST
    @Path("/logboekafwijkingen/_afhandelen")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    fun handelAf(
        @HeaderParam(HttpHeaders.AUTHORIZATION) autorisatie: String?,
        @HeaderParam("X-Beheerder-Token") beheerder: String?,
        verzoek: AfhandelenRequest,
    ): MagazijnAfgehandeld?

    companion object {
        const val CONFIG = "magazijn-beheerpoort"

        /** De omgevingsvariabele met het adres, voor meldingen over de inrichting. */
        const val ADRES = "MAGAZIJN_BEHEERPOORT_URL"
    }
}

/**
 * Elk veld is nullable, ook wat de spec verplicht stelt: van een ontbrekend getal maakt Jackson anders
 * stil een 0, en dan leest een onvolledig antwoord als "er wacht niets". [Magazijnlezer] weigert het.
 */
data class Magazijnlijst(
    val aanmeldingen: List<Magazijnaanmelding?>?,
    val bestemmingen: List<Magazijnbestemming?>?,
    val page: Int?,
    val pageSize: Int?,
    val totalElements: Long?,
    val totalPages: Long?,
)

data class Magazijnbestemming(val doel: String?, val aantal: Long?)

/** [oorzaak] als tekst: een nieuwer magazijn kan een oorzaak noemen die dit portaal niet kent. */
data class Magazijnaanmelding(
    val id: Long?,
    val doel: String?,
    val wachtSinds: Instant?,
    val pogingen: Int?,
    val volgendePoging: Instant?,
    val oorzaak: String?,
    val httpStatus: Int?,
)

/** Hoeveel aanmeldingen weer in de wachtrij staan. */
data class MagazijnOpnieuwAangeboden(val aantal: Int?)

/** De instellingen van het magazijn die aandacht vragen; leeg als er geen zijn. */
data class Magazijninstellingen(val meldingen: List<Magazijninstelling?>?)

/** [soort] als tekst, om dezelfde reden als de oorzaak hierboven. */
data class Magazijninstelling(val code: String?, val soort: String?, val instelling: String?)

/** Een pagina uit het spoor van beheerhandelingen. */
data class Magazijnhandelingen(
    val handelingen: List<Magazijnhandeling?>?,
    val page: Int?,
    val pageSize: Int?,
    val totalElements: Long?,
    val totalPages: Long?,
)

/** [soort] en [uitkomst] als tekst, om dezelfde reden als de oorzaak hierboven. */
data class Magazijnhandeling(
    val id: Long?,
    val begonnenOp: Instant?,
    val beheerder: String?,
    val soort: String?,
    val betreft: String?,
    val uitkomst: String?,
)

/** Een pagina uit de werklijst van het logboek. */
data class Magazijnafwijkingen(
    val afwijkingen: List<Magazijnafwijking?>?,
    val page: Int?,
    val pageSize: Int?,
    val totalElements: Long?,
    val totalPages: Long?,
)

/** [soort] als tekst, om dezelfde reden als de oorzaak hierboven. */
data class Magazijnafwijking(
    val id: Long?,
    val opgetredenOp: Instant?,
    val soort: String?,
    val betreft: String?,
    val afgehandeldOp: Instant?,
)

data class MagazijnAfgehandeld(val wasAlAfgehandeld: Boolean?)

class MagazijnclientOpties : StilstandClientOpties("quarkus.rest-client.${MagazijnClient.CONFIG}.read-timeout")
