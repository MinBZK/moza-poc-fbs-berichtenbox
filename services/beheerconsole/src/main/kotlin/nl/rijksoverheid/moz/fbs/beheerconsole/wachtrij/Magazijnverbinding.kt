package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang
import nl.rijksoverheid.moz.fbs.common.BeheerpoortTransport
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.util.Optional

/**
 * Hoe dit portaal zijn magazijn bereikt. De start controleert de instellingen, zodat een verkeerde
 * niet pas bij het eerste scherm opvalt:
 * - zonder adres start het portaal gewoon; de overige schermen werken, en de log noemt
 *   [NIET_INGERICHT];
 * - met een adres is buiten dev en test ook een token verplicht, want zonder weigert het magazijn
 *   elk verzoek;
 * - dat token gaat alleen over http als het pod-netwerk daar bewust voor gekozen is.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Magazijnverbinding(
    @ConfigProperty(name = "quarkus.rest-client.${MagazijnClient.CONFIG}.url") url: Optional<String>,
    @ConfigProperty(name = "beheerconsole.magazijn.beheerportaal-token") token: Optional<String>,
    @ConfigProperty(name = "beheerconsole.magazijn.beheerpoort-tls") tls: Optional<String>,
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
) {

    private val log = Logger.getLogger(Magazijnverbinding::class.java)

    private val adres = url.map(String::trim).orElse("")

    private val geheim = token.map(String::trim).orElse("")

    private val transport = tls.map(String::trim).orElse("")

    val ingericht: Boolean = adres.isNotEmpty()

    /** De waarde van de `Authorization`-header; `null` zonder token, dan stuurt het portaal er geen. */
    val autorisatie: String? = if (geheim.isEmpty()) null else "Bearer $geheim"

    fun controleer(@Observes start: StartupEvent) {
        if (!ingericht) {
            log.warnf("%s: geen MAGAZIJN_BEHEERPOORT_URL; het scherm van de wachtrij toont geen gegevens", NIET_INGERICHT)

            return
        }

        if (profiel in BeheerpoortToegang.PROFIELEN_ZONDER_TOKEN) return

        require(geheim.isNotEmpty()) {
            "MAGAZIJN_BEHEERPOORT_URL is gezet zonder BEHEERPORTAAL_TOKEN: het magazijn weigert dan elk verzoek"
        }

        if (adres.startsWith("https://")) return

        require(transport == PODNETWERK) {
            "MAGAZIJN_BEHEERPOORT_URL begint niet met https://: het token gaat dan leesbaar over het netwerk. Gebruik " +
                "https, of zet FBS_BEHEERPOORT_TLS=$PODNETWERK als dat bewust is."
        }

        log.warnf("%s: het token voor het magazijn gaat zonder TLS over het pod-netwerk", BeheerpoortTransport.ONVERSLEUTELD)
    }

    companion object {
        /** Greppable marker; de waarde wijzigt niet zonder de alertregel die eraan hangt. */
        const val NIET_INGERICHT = "WACHTRIJ_NIET_INGERICHT"

        private const val PODNETWERK = "podnetwerk"
    }
}
