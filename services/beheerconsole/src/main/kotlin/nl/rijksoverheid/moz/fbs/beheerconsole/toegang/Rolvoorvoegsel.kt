package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.Startup
import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.util.Optional

/** Het voorvoegsel waarmee de rollen van dit portaal in Keycloak beginnen. */
interface Rolvoorvoegsel {
    val waarde: String

    /** De OIN van het magazijn waar dit portaal bij hoort; `null` in het stelselportaal. */
    val oin: String? get() = null
}

/** `stelsel-meekijker` enzovoort. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.STELSEL)
@ApplicationScoped
class StelselRolvoorvoegsel : Rolvoorvoegsel {
    override val waarde = "stelsel-"
}

/**
 * `magazijn-<OIN>-meekijker` enzovoort. De OIN bindt een rol aan één magazijn: de magazijnportalen
 * van een omgeving kunnen één realm delen, en een gebruiker kan rollen voor meer magazijnen hebben.
 * Zonder geldige OIN start het portaal niet: zonder voorvoegsel zou geen enkele rol gelden, en dat
 * zou pas opvallen als niemand meer binnenkomt.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@Startup
@ApplicationScoped
class MagazijnRolvoorvoegsel(
    @ConfigProperty(name = "beheerconsole.magazijn.oin") oin: Optional<String>,
) : Rolvoorvoegsel {
    override val oin: String = geldig(oin.orElse(""))

    override val waarde = "magazijn-${this.oin}-"

    companion object {
        fun geldig(oin: String): String = try {
            Oin(oin.trim()).waarde
        } catch (e: DomainValidationException) {
            throw IllegalArgumentException("MAGAZIJN_OIN is geen geldige OIN: ${e.message}", e)
        }
    }
}
