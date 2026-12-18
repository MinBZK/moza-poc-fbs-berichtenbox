package nl.rijksoverheid.moz.fbs.beheerconsole.toegang

/**
 * De rollen in een beheerportaal, zoals resources ze noemen (`@RolesAllowed(Rol.BEHEERDER)`). In
 * Keycloak dragen ze het voorvoegsel van het portaal; [Rolvertaling] haalt dat eraf, zodat een
 * resource niet hoeft te weten in welk portaal hij draait.
 */
object Rol {
    /** Toestand bekijken, zonder iets te veranderen. */
    const val MEEKIJKER = "meekijker"

    /** Beheerhandelingen doen; omvat meekijken. */
    const val BEHEERDER = "beheerder"

    /**
     * Verwerkingen uit het logboek opvragen. Omvat niets anders: alleen hier komen persoonsgegevens van
     * ondernemers in beeld, dus wie dit nodig heeft, krijgt niet vanzelf meer.
     */
    const val LOGBOEKINZAGE = "logboekinzage"

    val ALLE = setOf(MEEKIJKER, BEHEERDER, LOGBOEKINZAGE)
}
