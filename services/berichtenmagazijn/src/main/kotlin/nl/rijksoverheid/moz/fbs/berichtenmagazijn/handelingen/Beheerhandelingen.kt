package nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen

import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Commituitkomst
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger

/** Een handeling die een beheerder in het portaal kan doen. De namen staan ook in de spec van de beheerportaal-API. */
enum class Handelingsoort {
    BERICHT_AANGELEVERD,
    AANMELDINGEN_OPNIEUW_AANGEBODEN,
    LOGBOEKAFWIJKING_AFGEHANDELD,
}

enum class Handelinguitkomst {
    /** Vastgelegd, maar nooit afgerond: het is niet bekend of de handeling slaagde. */
    BEGONNEN,
    GESLAAGD,
    MISLUKT,
}

/**
 * Voert beheerhandelingen uit en legt vast wie ze deed. Elke handeling van een beheerder gaat hierlangs:
 * zonder vastgestelde [Beheerder] is hij niet aan te roepen, en lukt het vastleggen niet, dan gaat de
 * handeling niet door.
 */
@ApplicationScoped
class Beheerhandelingen(private val opslag: BeheerhandelingOpslag) {

    private val log = Logger.getLogger(Beheerhandelingen::class.java)

    /**
     * [betreft] haalt uit het resultaat wat er veranderde, zoals een bericht-id. Nooit een
     * identificatienummer van een ontvanger: het spoor is er voor iedereen die het mag inzien. [vooraf] is wat
     * daarvan al bekend is, en blijft staan als de handeling niet slaagt.
     */
    fun <T> voerUit(beheerder: Beheerder, soort: Handelingsoort, betreft: (T) -> String?, vooraf: String? = null, handeling: () -> T): T {
        val id = opslag.begin(beheerder, soort, vooraf)

        val resultaat = try {
            handeling()
        } catch (@Suppress("TooGenericExceptionCaught") ex: Throwable) {
            // Throwable: ook na een Error, zoals een tekort aan geheugen, hoort de uitkomst in het spoor.
            if (Commituitkomst.onzeker(ex)) {
                // De handeling kan gelukt zijn. "Mislukt" zou de beheerder haar laten herhalen.
                log.warnf("%s: niet zeker of handeling %d (%s) slaagde; hij blijft op BEGONNEN staan", NIET_AFGEROND, id, soort)
            } else {
                rondAf(id, soort, Handelinguitkomst.MISLUKT, null)
            }

            throw ex
        }

        rondAf(id, soort, Handelinguitkomst.GESLAAGD, betreft(resultaat))

        return resultaat
    }

    // De handeling is al gedaan (of mislukt) en niet terug te draaien. Faalt het afronden, dan blijft de rij
    // op BEGONNEN staan; de beheerder een fout geven zou hem de handeling laten herhalen.
    private fun rondAf(id: Long, soort: Handelingsoort, uitkomst: Handelinguitkomst, betreft: String?) {
        try {
            opslag.rondAf(id, uitkomst, betreft)
        } catch (@Suppress("TooGenericExceptionCaught") ex: Exception) {
            // Exception: faalt pas de commit, dan is dat een checked RollbackException.
            log.errorf(Foutspoor.van(ex), "%s: handeling %d (%s) is %s, maar staat nog op BEGONNEN", NIET_AFGEROND, id, soort, uitkomst)
        }
    }

    companion object {
        /** Greppable marker voor alert-routing; de operator-handleiding noemt de waarde, dus wijzig ze samen. */
        const val NIET_AFGEROND = "BEHEERHANDELING_NIET_AFGEROND"
    }
}
