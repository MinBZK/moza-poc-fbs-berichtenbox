package nl.rijksoverheid.moz.fbs.beheerconsole.handelingen

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.oidc.AccessTokenCredential
import io.quarkus.security.identity.SecurityIdentity
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.HandelingenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Handeling
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Handelingenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnhandeling
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnlezer

/**
 * Wie welke beheerhandeling deed bij het eigen magazijn. Het token van de beheerder gaat mee: het magazijn
 * controleert zelf wie het vraagt en met welke rol, en vertrouwt daarvoor niet op dit portaal.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.BEHEERDER, Rol.LOGBOEKINZAGE)
class HandelingenResource(
    private val magazijn: Magazijnlezer,
    private val identiteit: SecurityIdentity,
) : HandelingenApi {

    // `Int?`, al vult de spec een standaardwaarde in: met `Int` maakt Kotlin een bridge method voor de
    // `Integer` van de interface, zonder @RolesAllowed, en dan weigert Quarkus elk verzoek.
    override fun getHandelingen(page: Int?, pageSize: Int?): Handelingenlijst {
        val pagina = page ?: 0
        val paginagrootte = pageSize ?: STANDAARD_PAGINAGROOTTE
        val beheerder = identiteit.getCredential(AccessTokenCredential::class.java)?.token

        val lijst = magazijn.lees(WAT, TOEGANGSMIDDEL) { handelingen(it, beheerder, pagina, paginagrootte) }

        return Handelingenlijst(
            lijst.handelingen.verplicht().map { handeling(it.verplicht()) },
            lijst.page.verplicht(),
            lijst.pageSize.verplicht(),
            lijst.totalElements.verplicht(),
            lijst.totalPages.verplicht(),
            Links(Link("/api/v1/handelingen?page=$pagina&pageSize=$paginagrootte")),
        )
    }

    private fun handeling(h: Magazijnhandeling) =
        Handeling(h.id.verplicht(), h.begonnenOp.verplicht(), h.beheerder.verplicht(), soort(h.soort.verplicht()), uitkomst(h.uitkomst.verplicht()))
            .betreft(h.betreft)

    private fun <T : Any> T?.verplicht(): T = magazijn.verplicht(WAT, this)

    // Een nieuwer magazijn kan een soort of uitkomst noemen die dit portaal niet kent.
    private fun soort(naam: String): Handeling.SoortEnum =
        Handeling.SoortEnum.entries.firstOrNull { it.name == naam } ?: Handeling.SoortEnum.ONBEKEND

    private fun uitkomst(naam: String): Handeling.UitkomstEnum =
        Handeling.UitkomstEnum.entries.firstOrNull { it.name == naam } ?: Handeling.UitkomstEnum.ONBEKEND

    private companion object {
        const val WAT = "Handelingen"
        const val STANDAARD_PAGINAGROOTTE = 20
        const val TOEGANGSMIDDEL =
            "het token van het portaal (BEHEERPORTAAL_TOKEN) of van de beheerder (BEHEERPORTAAL_OIDC_ISSUER en BEHEERPORTAAL_OIDC_CLIENT_ID van het magazijn)"
    }
}
