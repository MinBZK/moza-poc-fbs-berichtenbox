package nl.rijksoverheid.moz.fbs.beheerconsole.stelsel

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.common.OutboundTlsValidator
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.util.Optional

/** Of dit portaal zonder stelselregister mag starten. */
interface Stelselregistereis {
    val verplicht: Boolean
}

/** Het stelseldocument is de kern van dit portaal. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.STELSEL)
@ApplicationScoped
class StelselportaalEis : Stelselregistereis {
    override val verplicht = true
}

/** Alleen het scherm van de aansluiting leest het document; de andere schermen werken zonder. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class MagazijnportaalEis : Stelselregistereis {
    override val verplicht = false
}

/**
 * Controles bij de start, zodat een verkeerde instelling de boot laat falen en niet pas het eerste
 * scherm:
 * - zonder adres start alleen een portaal dat het stelselregister niet nodig heeft
 *   ([Stelselregistereis]), met [NIET_INGERICHT] in de log;
 * - met een adres zijn de uitgever en de omgeving verplicht, anders accepteert het portaal een
 *   document van wie dan ook;
 * - het stelselregister buiten dev en test alleen over https, zoals elk uitgaand adres in de keten;
 * - buiten dev en test een vastgelegde root. Zonder root controleert de console niets en toont hij
 *   elke lijst die het stelselregister-adres teruggeeft; dat mag alleen bewust, met
 *   [ZONDER_ROOT_ALERT_TOKEN] in de log bij elke start.
 */
@ApplicationScoped
class StelselregisterAdres(
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
    @ConfigProperty(name = "quarkus.rest-client.stelselregister.url") url: Optional<String>,
    private val config: StelseldocumentConfig,
    private val eis: Stelselregistereis,
) {

    private val log = Logger.getLogger(StelselregisterAdres::class.java)

    private val adres = url.map(String::trim).orElse("")

    val ingericht: Boolean = adres.isNotEmpty()

    fun controleer(@Observes start: StartupEvent) {
        if (!ingericht) {
            require(!eis.verplicht) { "STELSELREGISTER_URL ontbreekt: dit portaal toont het stelseldocument van dat adres" }

            log.warnf("%s: geen STELSELREGISTER_URL; het scherm van de aansluiting toont geen gegevens", NIET_INGERICHT)

            return
        }

        require(gevuld(config.uitgever())) { "STELSELDOCUMENT_UITGEVER_OIN ontbreekt: van wie het stelseldocument hoort te komen" }
        require(gevuld(config.omgeving())) { "STELSELDOCUMENT_OMGEVING ontbreekt: voor welke omgeving het stelseldocument hoort te gelden" }

        OutboundTlsValidator.requireHttps(profiel, adres, "quarkus.rest-client.stelselregister.url")

        if (config.root().isPresent || profiel in PROFIELEN_ZONDER_ROOT_EIS) return

        require(config.unsafeZonderRoot()) {
            "STELSELDOCUMENT_ROOT_PEM ontbreekt in profiel '$profiel': zonder root is het stelseldocument niet te " +
                "verifiëren. Zet hem, of zet FBS_BEHEERCONSOLE_UNSAFE_ZONDER_ROOT=true als dat bewust is."
        }

        log.warnf("%s: geen root vastgelegd in profiel '%s'; het stelseldocument wordt getoond zonder verificatie.", ZONDER_ROOT_ALERT_TOKEN, profiel)
    }

    private fun gevuld(waarde: Optional<String>) = waarde.filter(String::isNotBlank).isPresent

    companion object {
        /** Greppable marker; ops hangt hier een alert-regel aan, dus de waarde wijzigt niet zonder die mee te verhuizen. */
        const val ZONDER_ROOT_ALERT_TOKEN = "STELSELDOCUMENT_NIET_GETOETST"

        /** Greppable marker; de README noemt de waarde, dus wijzig ze samen. */
        const val NIET_INGERICHT = "STELSELREGISTER_NIET_INGERICHT"

        private val PROFIELEN_ZONDER_ROOT_EIS = setOf("dev", "test")
    }
}
