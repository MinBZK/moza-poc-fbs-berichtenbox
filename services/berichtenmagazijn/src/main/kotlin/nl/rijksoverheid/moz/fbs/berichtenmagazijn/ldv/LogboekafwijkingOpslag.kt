package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import jakarta.transaction.Transactional
import jakarta.transaction.Transactional.TxType
import java.time.Instant

/** [betreft] wijst de verwerking aan, zonder gegevens van een ontvanger. */
data class Logboekafwijking(val opgetredenOp: Instant, val soort: LogboekMeting.Waarschuwing, val betreft: String)

data class BewaardeAfwijking(val id: Long, val afwijking: Logboekafwijking)

data class Afwijkingenpagina(val afwijkingen: List<BewaardeAfwijking>, val totaal: Long)

@ApplicationScoped
class LogboekafwijkingOpslag(private val entityManager: EntityManager) {

    @Transactional(TxType.REQUIRES_NEW)
    fun bewaar(afwijking: Logboekafwijking) {
        entityManager.createNativeQuery("INSERT INTO logboekafwijkingen (opgetreden_op, soort, betreft) VALUES (?1, ?2, ?3)")
            .setParameter(1, afwijking.opgetredenOp)
            .setParameter(2, afwijking.soort.name)
            .setParameter(3, afwijking.betreft)
            .executeUpdate()
    }

    /** De nieuwste eerst. */
    @Transactional
    fun lees(pagina: Int, paginagrootte: Int): Afwijkingenpagina {
        val totaal = entityManager.createNativeQuery("SELECT COUNT(*) FROM logboekafwijkingen").singleResult as Number

        @Suppress("UNCHECKED_CAST")
        val rijen = entityManager.createNativeQuery(
            "SELECT id, opgetreden_op, soort, betreft FROM logboekafwijkingen ORDER BY opgetreden_op DESC, id DESC",
        )
            .setFirstResult(Math.multiplyExact(pagina, paginagrootte))
            .setMaxResults(paginagrootte)
            .resultList as List<Array<Any?>>

        return Afwijkingenpagina(rijen.map(::afwijking), totaal.toLong())
    }

    private fun afwijking(rij: Array<Any?>) = BewaardeAfwijking(
        id = (rij[0] as Number).toLong(),
        afwijking = Logboekafwijking(
            opgetredenOp = rij[1] as Instant,
            soort = LogboekMeting.Waarschuwing.valueOf(rij[2] as String),
            betreft = rij[3] as String,
        ),
    )
}
