package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.oidc.AccessTokenCredential
import io.quarkus.security.identity.SecurityIdentity
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.BadRequestException
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.UriInfo
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.AanmeldingenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Aanmelding
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Aanmeldingenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Bestemming
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.OpnieuwAanbiedenRequest
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.OpnieuwAangeboden
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import java.time.Clock

/** De publicatie-wachtrij van het eigen magazijn, gelezen en bediend op zijn beheerpoort. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class WachtrijResource(
    private val magazijn: Magazijnlezer,
    private val klok: Clock,
    private val identiteit: SecurityIdentity,
    @param:Context private val adres: UriInfo,
) : AanmeldingenApi {

    // `Int?`, al vult de spec een standaardwaarde in: met `Int` maakt Kotlin een bridge method voor de
    // `Integer` van de interface, zonder @RolesAllowed, en dan weigert Quarkus elk verzoek.
    override fun getAanmeldingen(status: String, page: Int?, pageSize: Int?): Aanmeldingenlijst {
        weigerDubbelOfLeeg()

        val pagina = page ?: 0
        val paginagrootte = pageSize ?: STANDAARD_PAGINAGROOTTE

        val lijst = magazijn.lees(WAT) { aanmeldingen(it, status, pagina, paginagrootte) }

        return Aanmeldingenlijst(
            lijst.aanmeldingen.verplicht().map { aanmelding(it.verplicht()) },
            // Een ouder magazijn geeft ze niet mee, en kent het opnieuw aanbieden dan ook niet.
            lijst.bestemmingen.orEmpty().map { bestemming(it.verplicht()) },
            klok.instant(),
            lijst.page.verplicht(),
            lijst.pageSize.verplicht(),
            lijst.totalElements.verplicht(),
            lijst.totalPages.verplicht(),
            Links(Link("/api/v1/aanmeldingen?status=$status&page=$pagina&pageSize=$paginagrootte")),
        )
    }

    // De header is al getoetst door Herkomstcontrole.
    @RolesAllowed(Rol.BEHEERDER)
    override fun postAanmeldingenHeraanbieden(xBeheerportaal: String, opnieuwAanbiedenRequest: OpnieuwAanbiedenRequest): OpnieuwAangeboden {
        val beheerder = identiteit.getCredential(AccessTokenCredential::class.java)?.token
        val aangeboden = magazijn.lees(OPNIEUW, Magazijnlezer.BEIDE_TOKENS) { biedOpnieuwAan(it, beheerder, opnieuwAanbiedenRequest) }

        return OpnieuwAangeboden(magazijn.verplicht(OPNIEUW, aangeboden.aantal))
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

    private fun bestemming(b: Magazijnbestemming) = Bestemming(b.doel.verplicht(), b.aantal.verplicht())

    private fun <T : Any> T?.verplicht(): T = magazijn.verplicht(WAT, this)

    private fun oorzaak(naam: String): Aanmelding.OorzaakEnum =
        Aanmelding.OorzaakEnum.entries.firstOrNull { it.name == naam } ?: Aanmelding.OorzaakEnum.ONBEKEND

    private companion object {
        const val WAT = "Wachtrij"
        const val OPNIEUW = "Antwoord op het opnieuw aanbieden"
        const val STANDAARD_PAGINAGROOTTE = 20
        val PARAMETERS = setOf("status", "page", "pageSize")
    }
}
