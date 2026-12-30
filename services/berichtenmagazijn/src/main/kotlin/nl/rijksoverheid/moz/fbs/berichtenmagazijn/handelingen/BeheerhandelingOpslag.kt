package nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen

import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import jakarta.transaction.Transactional
import jakarta.transaction.Transactional.TxType
import java.time.Clock
import java.time.Instant

/** [betreft] is bij een handeling die niet slaagde hooguit wat vooraf bekend was. */
data class Beheerhandeling(
    val id: Long,
    val begonnenOp: Instant,
    val beheerder: String,
    val soort: Handelingsoort,
    val betreft: String?,
    val uitkomst: Handelinguitkomst,
)

data class Handelingenpagina(val handelingen: List<Beheerhandeling>, val totaal: Long)

/**
 * Het spoor van beheerhandelingen in de database. Schrijven gaat in een eigen transactie: het spoor blijft
 * ook staan als de handeling zelf wordt teruggedraaid.
 */
@ApplicationScoped
class BeheerhandelingOpslag(private val entityManager: EntityManager, private val klok: Clock) {

    @Transactional(TxType.REQUIRES_NEW)
    fun begin(beheerder: Beheerder, soort: Handelingsoort, betreft: String?): Long = (
        entityManager.createNativeQuery(
            "INSERT INTO beheerhandelingen (begonnen_op, beheerder, handeling, betreft, uitkomst) " +
                "VALUES (?1, ?2, ?3, CAST(?4 AS VARCHAR), 'BEGONNEN') RETURNING id",
        )
            .setParameter(1, klok.instant())
            .setParameter(2, beheerder.sub)
            .setParameter(3, soort.name)
            .setParameter(4, betreft)
            .singleResult as Number
        ).toLong()

    /** Zonder [betreft] blijft staan wat er bij het begin al bekend was. */
    @Transactional(TxType.REQUIRES_NEW)
    fun rondAf(id: Long, uitkomst: Handelinguitkomst, betreft: String?) {
        entityManager.createNativeQuery("UPDATE beheerhandelingen SET uitkomst = ?1, betreft = COALESCE(CAST(?2 AS VARCHAR), betreft) WHERE id = ?3")
            .setParameter(1, uitkomst.name)
            .setParameter(2, betreft)
            .setParameter(3, id)
            .executeUpdate()
    }

    /** De nieuwste eerst. */
    @Transactional
    fun lees(pagina: Int, paginagrootte: Int): Handelingenpagina {
        val totaal = entityManager.createNativeQuery("SELECT COUNT(*) FROM beheerhandelingen").singleResult as Number

        @Suppress("UNCHECKED_CAST")
        val rijen = entityManager.createNativeQuery(
            "SELECT id, begonnen_op, beheerder, handeling, betreft, uitkomst FROM beheerhandelingen ORDER BY begonnen_op DESC, id DESC",
        )
            .setFirstResult(Math.multiplyExact(pagina, paginagrootte))
            .setMaxResults(paginagrootte)
            .resultList as List<Array<Any?>>

        return Handelingenpagina(rijen.map(::handeling), totaal.toLong())
    }

    @Transactional(TxType.REQUIRES_NEW)
    fun verwijderVoor(grens: Instant): Int =
        entityManager.createNativeQuery("DELETE FROM beheerhandelingen WHERE begonnen_op < ?1").setParameter(1, grens).executeUpdate()

    private fun handeling(rij: Array<Any?>) = Beheerhandeling(
        id = (rij[0] as Number).toLong(),
        begonnenOp = rij[1] as Instant,
        beheerder = rij[2] as String,
        soort = Handelingsoort.valueOf(rij[3] as String),
        betreft = rij[4]?.let { it as String },
        uitkomst = Handelinguitkomst.valueOf(rij[5] as String),
    )

    companion object {
        /** De breedte van de kolom. */
        const val MAX_BETREFT = 255
    }
}
