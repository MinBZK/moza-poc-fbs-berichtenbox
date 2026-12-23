package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.BadRequestException
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.Response
import jakarta.ws.rs.core.UriInfo
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.AanmeldingenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Aanmelding
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Aanmeldingenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.jboss.logging.Logger

/** De publicatie-wachtrij van het eigen magazijn, gelezen op zijn beheerpoort. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class WachtrijResource(
    @param:RestClient private val magazijn: MagazijnClient,
    private val verbinding: Magazijnverbinding,
    @param:Context private val adres: UriInfo,
) : AanmeldingenApi {

    private val log = Logger.getLogger(WachtrijResource::class.java)

    // `Int?`, al vult de spec een standaardwaarde in: met `Int` maakt Kotlin een bridge method voor de
    // `Integer` van de interface, zonder @RolesAllowed, en dan weigert Quarkus elk verzoek.
    override fun getAanmeldingen(status: String, page: Int?, pageSize: Int?): Aanmeldingenlijst {
        weigerDubbelOfLeeg()

        if (!verbinding.ingericht) throw configuratiefout("is niet ingesteld (MAGAZIJN_BEHEERPOORT_URL)")

        val pagina = page ?: 0
        val paginagrootte = pageSize ?: STANDAARD_PAGINAGROOTTE

        val lijst = try {
            magazijn.aanmeldingen(verbinding.autorisatie, status, pagina, paginagrootte)
        } catch (e: WebApplicationException) {
            throw foutantwoord(e)
        } catch (e: ProcessingException) {
            throw ketenfout("was niet bereikbaar of gaf een onleesbaar antwoord", e)
        } ?: throw ketenfout("gaf een leeg antwoord")

        return Aanmeldingenlijst(
            lijst.aanmeldingen.verplicht().map { aanmelding(it.verplicht()) },
            lijst.page.verplicht(),
            lijst.pageSize.verplicht(),
            lijst.totalElements.verplicht(),
            lijst.totalPages.verplicht(),
            Links(Link("/api/v1/aanmeldingen?status=$status&page=$pagina&pageSize=$paginagrootte")),
        )
    }

    // JAX-RS neemt van een dubbele parameter de eerste en leest een lege als afwezig; het magazijn weigert
    // beide. Hetzelfde verzoek hoort hier niet iets anders te betekenen.
    private fun weigerDubbelOfLeeg() {
        val fout = adres.queryParameters.filterKeys { it in PARAMETERS }.values.any { it.size != 1 || it.single().isBlank() }

        if (fout) throw BadRequestException("Elke parameter hoort hooguit één keer in het verzoek, met een waarde")
    }

    private fun aanmelding(a: Magazijnaanmelding) =
        Aanmelding(a.id.verplicht(), a.doel.verplicht(), a.wachtSinds.verplicht(), a.pogingen.verplicht(), a.volgendePoging.verplicht())
            .oorzaak(a.oorzaak?.let(::oorzaak))
            .httpStatus(a.httpStatus)

    private fun <T : Any> T?.verplicht(): T = this ?: throw ketenfout("gaf een onvolledig antwoord")

    private fun oorzaak(naam: String): Aanmelding.OorzaakEnum =
        Aanmelding.OorzaakEnum.entries.firstOrNull { it.name == naam } ?: Aanmelding.OorzaakEnum.ONBEKEND

    private fun foutantwoord(e: WebApplicationException): FbsFoutException = when (val status = e.response.status) {
        UNAUTHORIZED, FORBIDDEN -> configuratiefout("weigert het token (HTTP $status, BEHEERPORTAAL_TOKEN)", e)
        // De client meldt een body die hij niet kan lezen met de status van het antwoord zelf.
        in GESLAAGD -> ketenfout("gaf een onleesbaar antwoord", e)
        else -> ketenfout("antwoordde met HTTP $status", e)
    }

    private fun ketenfout(wat: String, oorzaak: Exception? = null): FbsFoutException =
        bronfout(Foutcode.KETEN_FOUT, wat, oorzaak)

    private fun configuratiefout(wat: String, oorzaak: Exception? = null): FbsFoutException =
        bronfout(Foutcode.CONFIGURATIE_MISMATCH, wat, oorzaak)

    private fun bronfout(code: Foutcode, wat: String, oorzaak: Exception?): FbsFoutException {
        log.warnf("Wachtrij niet gelezen: het magazijn %s%s", wat, oorzaak?.let { ": ${it.javaClass.simpleName}" }.orEmpty())

        return FbsFoutException(code, Response.Status.BAD_GATEWAY, "Het magazijn $wat", oorzaak)
    }

    private companion object {
        const val STANDAARD_PAGINAGROOTTE = 20
        val PARAMETERS = setOf("status", "page", "pageSize")
        const val UNAUTHORIZED = 401
        const val FORBIDDEN = 403
        val GESLAAGD = 200..299
    }
}
