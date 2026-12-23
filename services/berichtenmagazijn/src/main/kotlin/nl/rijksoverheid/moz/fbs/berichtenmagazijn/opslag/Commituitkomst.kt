package nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag

import jakarta.transaction.HeuristicCommitException
import jakarta.transaction.HeuristicMixedException
import java.sql.SQLException
import java.util.Collections
import java.util.IdentityHashMap
import javax.transaction.xa.XAException

/** Leest uit een mislukte transactie of de database haar toch kan hebben vastgelegd. */
internal object Commituitkomst {

    /**
     * `true` als de database de transactie mogelijk wél heeft vastgelegd. Dat kan alleen als
     * de COMMIT zelf verstuurd is en de bevestiging uitbleef.
     *
     * De pool meldt een mislukte `connection.commit()` als [XAException], en de
     * transactiemanager maakt daar een gewone rollback van: aan het type van de buitenste
     * fout is een onzekere commit dus niet te zien. Een [XAException] in de keten telt
     * daarom als onzeker, tenzij de database de transactie aantoonbaar afwees. Ook een
     * rollback die zelf mislukt levert een [XAException] op; die valt dan aan de kant van
     * een logregel te veel.
     */
    fun onzeker(fout: Throwable): Boolean {
        val keten = foutKeten(fout)

        if (keten.fouten.any { it is HeuristicMixedException || it is HeuristicCommitException }) return true

        // Voorbij de grens kan een commit-fout zitten.
        if (keten.afgekapt) return true

        if (keten.fouten.none { it is XAException }) return false

        return keten.fouten.filterIsInstance<SQLException>().none { afgewezen(it.sqlState) }
    }

    /** De SQLStates in de keten van [fout]; voor diagnose, zonder persoonsgegevens. */
    fun sqlStates(fout: Throwable): List<String> =
        foutKeten(fout).fouten.filterIsInstance<SQLException>().mapNotNull { it.sqlState }

    /**
     * Integriteit (`23`) en transactie-rollback (`40`): de database draaide de transactie
     * zelf terug. `40003` hoort er niet bij, dat is juist "uitkomst onbekend".
     */
    private fun afgewezen(sqlState: String?): Boolean {
        if (sqlState == null || sqlState == SQLSTATE_UITKOMST_ONBEKEND) return false

        return SQLSTATE_AFGEWEZEN.any(sqlState::startsWith)
    }

    private class FoutKeten(val fouten: Set<Throwable>, val afgekapt: Boolean)

    /**
     * [fout] met haar cause-keten én suppressed fouten. De transactiemanager hangt de
     * commit-fout als suppressed aan een `RollbackException` zonder cause; wie alleen
     * `cause` afloopt, ziet hem niet.
     */
    private fun foutKeten(fout: Throwable): FoutKeten {
        // Op identiteit: equals van een vreemde exceptieklasse zegt hier niets.
        val gezien = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val wachtrij = ArrayDeque(listOf(fout))

        while (wachtrij.isNotEmpty() && gezien.size < MAX_FOUTEN) {
            val huidige = wachtrij.removeFirst()

            if (!gezien.add(huidige)) continue

            huidige.cause?.let(wachtrij::add)
            wachtrij.addAll(huidige.suppressed)
        }

        return FoutKeten(gezien, afgekapt = wachtrij.any { it !in gezien })
    }

    private val SQLSTATE_AFGEWEZEN = listOf("23", "40")
    private const val SQLSTATE_UITKOMST_ONBEKEND = "40003"

    /** Begrenst het aflopen van de fout-keten; een cyclische keten is zeldzaam maar mogelijk. */
    const val MAX_FOUTEN = 32
}
