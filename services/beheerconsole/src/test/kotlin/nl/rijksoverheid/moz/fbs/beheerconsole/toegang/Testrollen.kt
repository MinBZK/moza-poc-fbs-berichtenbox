package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

/** De rollen zoals Keycloak ze in het token zet, voor `@TestSecurity` met [Rolvertaling]. */
object Testrollen {
    const val MAGAZIJN_A = "00000000000000100000"
    const val MAGAZIJN_B = "00000001823288444000"

    const val STELSEL_MEEKIJKER = "stelsel-meekijker"
    const val STELSEL_BEHEERDER = "stelsel-beheerder"
    const val STELSEL_LOGBOEKINZAGE = "stelsel-logboekinzage"

    const val MAGAZIJN_A_MEEKIJKER = "magazijn-$MAGAZIJN_A-meekijker"
    const val MAGAZIJN_A_BEHEERDER = "magazijn-$MAGAZIJN_A-beheerder"
    const val MAGAZIJN_A_LOGBOEKINZAGE = "magazijn-$MAGAZIJN_A-logboekinzage"
    const val MAGAZIJN_B_MEEKIJKER = "magazijn-$MAGAZIJN_B-meekijker"
}
