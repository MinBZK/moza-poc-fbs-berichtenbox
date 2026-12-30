package nl.rijksoverheid.moz.fbs.beheerconsole.logboek

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.oidc.AccessTokenCredential
import io.quarkus.security.identity.SecurityIdentity
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.LogboekApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afgehandeld
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.AfhandelenRequest
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Logboekafwijking
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Logboekafwijkingenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnafwijking
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnlezer
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode

/** De gevallen waarin het logboek van het eigen magazijn mogelijk niet klopt, lezen en afhandelen. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class LogboekafwijkingenResource(
    private val magazijn: Magazijnlezer,
    private val identiteit: SecurityIdentity,
) : LogboekApi {

    // `Int?`, al vult de spec een standaardwaarde in: met `Int` maakt Kotlin een bridge method voor de
    // `Integer` van de interface, zonder @RolesAllowed, en dan weigert Quarkus elk verzoek.
    override fun getLogboekafwijkingen(status: String, page: Int?, pageSize: Int?): Logboekafwijkingenlijst {
        val pagina = page ?: 0
        val paginagrootte = pageSize ?: STANDAARD_PAGINAGROOTTE
        val lijst = magazijn.lees(WAT) { logboekafwijkingen(it, status, pagina, paginagrootte) }

        return Logboekafwijkingenlijst(
            lijst.afwijkingen.verplicht().map { afwijking(it.verplicht()) },
            lijst.page.verplicht(),
            lijst.pageSize.verplicht(),
            lijst.totalElements.verplicht(),
            lijst.totalPages.verplicht(),
            Links(Link("/api/v1/logboekafwijkingen?status=$status&page=$pagina&pageSize=$paginagrootte")),
        )
    }

    // De header is al getoetst door Herkomstcontrole.
    @RolesAllowed(Rol.BEHEERDER)
    override fun postLogboekafwijkingenAfhandelen(xBeheerportaal: String, afhandelenRequest: AfhandelenRequest): Afgehandeld {
        val beheerder = identiteit.getCredential(AccessTokenCredential::class.java)?.token
        val gelezen = magazijn.lees(AFHANDELEN, Magazijnlezer.BEIDE_TOKENS, ::onbekendGeval) { handelAf(it, beheerder, afhandelenRequest) }

        return Afgehandeld(magazijn.verplicht(AFHANDELEN, gelezen.wasAlAfgehandeld))
    }

    /** Alleen een antwoord van het magazijn zelf: van een proxy ertussen is niet zeker wat er gebeurde. */
    private fun onbekendGeval(fout: WebApplicationException): FbsFoutException? {
        if (fout.response.status != Response.Status.BAD_REQUEST.statusCode) return null

        val probleem = runCatching { fout.response.readEntity(String::class.java) }.getOrNull().orEmpty()

        if (Foutcode.ONGELDIG_VERZOEK.uri.toString() !in probleem) return null

        return FbsFoutException(Foutcode.ONGELDIG_VERZOEK, Response.Status.BAD_REQUEST, "Dit geval staat niet op de werklijst van het magazijn")
    }

    private fun afwijking(a: Magazijnafwijking) =
        Logboekafwijking(a.id.verplicht(), a.opgetredenOp.verplicht(), soort(a.soort.verplicht()), a.betreft.verplicht())
            .afgehandeldOp(a.afgehandeldOp)

    private fun <T : Any> T?.verplicht(): T = magazijn.verplicht(WAT, this)

    // Een nieuwer magazijn kan een soort noemen die dit portaal niet kent.
    private fun soort(naam: String): Logboekafwijking.SoortEnum =
        Logboekafwijking.SoortEnum.entries.firstOrNull { it.name == naam } ?: Logboekafwijking.SoortEnum.ONBEKEND

    private companion object {
        const val WAT = "Logboekafwijkingen"
        const val AFHANDELEN = "Antwoord op het afhandelen"
        const val STANDAARD_PAGINAGROOTTE = 20
    }
}
