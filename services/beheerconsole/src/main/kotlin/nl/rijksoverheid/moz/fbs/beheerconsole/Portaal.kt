package nl.rijksoverheid.moz.fbs.beheerconsole

/**
 * Welk beheerportaal deze build is. Het is een build-time-property: een onderdeel dat niet bij het
 * portaal hoort, zit dan niet in de build en geen instelling bij het draaien kan het aanzetten.
 * De waarde gaat ook naar de build van de app (`BEHEERCONSOLE_PORTAAL`), zodat backend en schermen
 * altijd hetzelfde portaal zijn.
 */
object Portaal {
    const val SLEUTEL = "beheerconsole.portaal"

    /** De stelselbeheerder: BUS, het stelseldocument en de meldingen. */
    const val STELSEL = "stelsel"

    /** Een organisatie met een magazijn, naast dat magazijn. */
    const val MAGAZIJN = "magazijn"
}
