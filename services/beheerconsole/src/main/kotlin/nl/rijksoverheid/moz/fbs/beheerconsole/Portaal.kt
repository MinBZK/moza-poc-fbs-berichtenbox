package nl.rijksoverheid.moz.fbs.beheerconsole

import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvoorvoegsel
import org.jboss.logging.Logger

/**
 * Welk beheerportaal deze build is. Het is een build-time-property: wat niet bij het portaal hoort,
 * heeft in de build geen bean, route of scherm, dus geen instelling bij het draaien zet het aan.
 * De waarde gaat ook naar de build van de app (`BEHEERCONSOLE_PORTAAL`), zodat backend en schermen
 * altijd hetzelfde portaal zijn. Bij het draaien leest niets hem: in een image dat met een andere
 * waarde is gebouwd, staat in `application.properties` nog de standaard.
 */
object Portaal {
    const val SLEUTEL = "beheerconsole.portaal"

    /** De stelselbeheerder: de aangesloten magazijnen, het stelseldocument en de meldingen. */
    const val STELSEL = "stelsel"

    /** Een organisatie met een magazijn, naast dat magazijn. */
    const val MAGAZIJN = "magazijn"

    val ALLE = setOf(STELSEL, MAGAZIJN)
}

/**
 * Zegt bij de start welk portaal deze build is; de configuratie bij het draaien kan dat niet, zie
 * [Portaal]. Eén bean per portaal, omdat alleen een build-conditie de bouwkeuze kent.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.STELSEL)
@ApplicationScoped
class StelselportaalStart(private val voorvoegsel: Rolvoorvoegsel) {
    fun meld(@Observes start: StartupEvent) = meldPortaal(Portaal.STELSEL, voorvoegsel)
}

/** Met de rollen erbij: een verwisselde of verkeerde MAGAZIJN_OIN valt zo in de startregel op. */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class MagazijnportaalStart(private val voorvoegsel: Rolvoorvoegsel) {
    fun meld(@Observes start: StartupEvent) = meldPortaal(Portaal.MAGAZIJN, voorvoegsel)
}

private fun meldPortaal(portaal: String, voorvoegsel: Rolvoorvoegsel) {
    Logger.getLogger(Portaal::class.java).info("Beheerportaal: $portaal, rollen ${voorvoegsel.waarde}*")
}
