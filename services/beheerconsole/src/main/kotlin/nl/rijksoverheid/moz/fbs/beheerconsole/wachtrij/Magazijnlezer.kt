package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import org.eclipse.microprofile.rest.client.inject.RestClient

/** Leest bij het eigen magazijn, met het token van dit portaal. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Magazijnlezer(
    @param:RestClient private val magazijn: MagazijnClient,
    private val verbinding: Magazijnverbinding,
) {

    /**
     * [wat] is het onderdeel zoals de log het noemt, met een hoofdletter; [toegangsmiddel] wat het magazijn kan weigeren.
     * [weigering]: zie [Bronlezer.lees].
     */
    fun <T : Any> lees(
        wat: String,
        toegangsmiddel: String = PORTAALTOKEN,
        weigering: (WebApplicationException) -> FbsFoutException? = { null },
        vraag: MagazijnClient.(autorisatie: String?) -> T?,
    ): T {
        val bron = bron(wat, toegangsmiddel)

        if (!verbinding.ingericht) throw bron.configuratiefout("is niet ingesteld (${MagazijnClient.ADRES})")

        return bron.lees(weigering) { magazijn.vraag(verbinding.autorisatie) }
    }

    /** Een verplicht veld uit het antwoord. */
    fun <T : Any> verplicht(wat: String, waarde: T?): T = bron(wat).verplicht(waarde)

    private fun bron(wat: String, toegangsmiddel: String = PORTAALTOKEN) = Bronlezer("Het magazijn", wat, toegangsmiddel)

    companion object {
        private const val PORTAALTOKEN = "het token (BEHEERPORTAAL_TOKEN)"

        /** Wat het magazijn kan weigeren als het verzoek ook het token van de beheerder draagt. */
        const val BEIDE_TOKENS =
            "het token van het portaal (BEHEERPORTAAL_TOKEN) of van de beheerder (BEHEERPORTAAL_OIDC_ISSUER en BEHEERPORTAAL_OIDC_CLIENT_ID van het magazijn)"
    }
}
