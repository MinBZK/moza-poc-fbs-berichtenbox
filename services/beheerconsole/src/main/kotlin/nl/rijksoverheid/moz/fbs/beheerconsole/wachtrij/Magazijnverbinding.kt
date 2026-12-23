package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang
import nl.rijksoverheid.moz.fbs.common.BeheerpoortTransport
import org.eclipse.microprofile.config.Config
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.net.URI
import java.util.Optional

/**
 * Hoe dit portaal zijn magazijn bereikt, en het doorgeefluik naar de FSC-manager ernaast. Beide krijgen
 * hetzelfde token, dus voor beide gelden dezelfde eisen. De start controleert de instellingen, zodat een verkeerde
 * niet pas bij het eerste scherm opvalt:
 * - zonder adres start het portaal gewoon; de overige schermen werken. Zonder beheerpoort noemt de log
 *   [NIET_INGERICHT]; het doorgeefluik is er alleen voor een magazijn dat FSC gebruikt;
 * - een adres is een volledige `http(s)`-URL, in elk profiel;
 * - met een adres is buiten dev en test ook een token verplicht, want zonder weigert het magazijn
 *   elk verzoek;
 * - dat token gaat alleen over http als daar met `podnetwerk` bewust voor gekozen is, en over https
 *   alleen als de client het certificaat controleert: anders krijgt wie zich op het adres meldt het token.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Magazijnverbinding(
    @ConfigProperty(name = "quarkus.rest-client.${MagazijnClient.CONFIG}.url") url: Optional<String>,
    @ConfigProperty(name = "quarkus.rest-client.${ContractenClient.CONFIG}.url") contractenUrl: Optional<String>,
    @ConfigProperty(name = "beheerconsole.magazijn.beheerportaal-token") token: Optional<String>,
    @ConfigProperty(name = "beheerconsole.magazijn.beheerpoort-tls") tls: Optional<String>,
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
    private val config: Config,
) {

    private val log = Logger.getLogger(Magazijnverbinding::class.java)

    private val beheerpoort = Adres("MAGAZIJN_BEHEERPOORT_URL", MagazijnClient.CONFIG, url.orElse(""))

    private val contracten = Adres("MAGAZIJN_CONTRACTEN_URL", ContractenClient.CONFIG, contractenUrl.orElse(""))

    private val geheim = token.map(String::trim).orElse("")

    private val transport = tls.map(String::trim).orElse("")

    val ingericht: Boolean = beheerpoort.gezet

    /** Is er een doorgeefluik naar de FSC-manager? */
    val contractenIngericht: Boolean = contracten.gezet

    /** De waarde van de `Authorization`-header; `null` zonder token, dan stuurt het portaal er geen. */
    val autorisatie: String? = if (geheim.isEmpty()) null else "Bearer $geheim"

    fun controleer(@Observes start: StartupEvent) {
        if (!ingericht) {
            log.warnf("%s: geen MAGAZIJN_BEHEERPOORT_URL; de wachtrij en de instellingen van het magazijn zijn niet te zien", NIET_INGERICHT)
        }

        listOf(beheerpoort, contracten).filter(Adres::gezet).forEach(::controleer)
    }

    private fun controleer(adres: Adres) {
        val schema = adres.schema()

        if (profiel in BeheerpoortToegang.PROFIELEN_ZONDER_TOKEN) return

        require(geheim.isNotEmpty()) {
            "${adres.instelling} is gezet zonder BEHEERPORTAAL_TOKEN: elk verzoek wordt dan geweigerd"
        }

        if (schema == "https") {
            val gebreken = certificaatcontroleUit("quarkus.rest-client.${adres.client}")

            require(gebreken.isEmpty()) {
                "De client controleert het certificaat op ${adres.instelling} niet (${gebreken.joinToString()}): het token kan dan bij " +
                    "een ander terechtkomen. Leg de uitgever van het certificaat vast met quarkus.tls.<naam>.trust-store."
            }

            return
        }

        require(transport == PODNETWERK) {
            "${adres.instelling} begint niet met https://: het token gaat dan leesbaar over het netwerk. Gebruik " +
                "https, of zet FBS_BEHEERPOORT_TLS=$PODNETWERK als dat bewust is."
        }

        log.warnf("%s: het token gaat zonder TLS over het pod-netwerk (%s)", BeheerpoortTransport.ONVERSLEUTELD, adres.instelling)
    }

    /** De instellingen waarmee de REST-client elk certificaat of elke hostnaam accepteert. */
    private fun certificaatcontroleUit(client: String): List<String> {
        val naam = tekst("$client.tls-configuration-name") ?: tekst("quarkus.rest-client.tls-configuration-name")
        val tls = listOf("quarkus.tls") + naam?.let { listOf("quarkus.tls.$it", "quarkus.tls.\"$it\"") }.orEmpty()

        val clients = listOf("quarkus.rest-client", client)

        return tls.map { "$it.trust-all" }.filter { schakelaar(it) == true } +
            tls.map { "$it.hostname-verification-algorithm" }.filter { tekst(it).equals("NONE", ignoreCase = true) } +
            clients.map { "$it.verify-host" }.filter { schakelaar(it) == false } +
            clients.map { "$it.hostname-verifier" }.filter { tekst(it).orEmpty().endsWith("NoopHostnameVerifier") }
    }

    // Met de omzetting van Quarkus zelf: die leest ook `1`, `yes` en `on` als aan, en al het andere als uit.
    private fun schakelaar(sleutel: String): Boolean? = config.getOptionalValue(sleutel, Boolean::class.javaObjectType).orElse(null)

    private fun tekst(sleutel: String): String? = config.getOptionalValue(sleutel, String::class.java).map(String::trim).orElse(null)

    /** Een adres dat het token krijgt: de omgevingsvariabele, de REST-client die hem leest, en de waarde. */
    private class Adres(val instelling: String, val client: String, private val url: String) {
        val gezet: Boolean = url.isNotBlank()

        // Op de waarde zoals de client hem leest, dus zonder trim: een newline eromheen maakt het adres onbruikbaar.
        fun schema(): String {
            val gelezen = runCatching { URI(url) }.getOrNull()
            val schema = gelezen?.scheme?.lowercase()

            require(schema in SCHEMAS && !gelezen?.host.isNullOrEmpty()) {
                "$instelling is geen volledige URL: verwacht http(s)://<host>:<poort>, zonder witruimte eromheen"
            }

            return checkNotNull(schema)
        }
    }

    companion object {
        /** Greppable marker voor alert-routing; de operator-handleiding noemt de waarde, dus wijzig ze samen. */
        const val NIET_INGERICHT = "WACHTRIJ_NIET_INGERICHT"

        private const val PODNETWERK = "podnetwerk"

        private val SCHEMAS = setOf("http", "https")
    }
}
