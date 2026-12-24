package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import org.eclipse.microprofile.rest.client.inject.RestClient

/** Leest bij het eigen magazijn, met het token van dit portaal. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Magazijnlezer(
    @param:RestClient private val magazijn: MagazijnClient,
    private val verbinding: Magazijnverbinding,
) {

    /** [wat] is het onderdeel zoals de log het noemt, met een hoofdletter; [toegangsmiddel] wat het magazijn kan weigeren. */
    fun <T : Any> lees(wat: String, toegangsmiddel: String = PORTAALTOKEN, vraag: MagazijnClient.(autorisatie: String?) -> T?): T {
        val bron = bron(wat, toegangsmiddel)

        if (!verbinding.ingericht) throw bron.configuratiefout("is niet ingesteld (MAGAZIJN_BEHEERPOORT_URL)")

        return bron.lees { magazijn.vraag(verbinding.autorisatie) }
    }

    /** Een verplicht veld uit het antwoord. */
    fun <T : Any> verplicht(wat: String, waarde: T?): T = bron(wat).verplicht(waarde)

    private fun bron(wat: String, toegangsmiddel: String = PORTAALTOKEN) = Bronlezer("Het magazijn", wat, toegangsmiddel)

    private companion object {
        const val PORTAALTOKEN = "het token (BEHEERPORTAAL_TOKEN)"
    }
}
