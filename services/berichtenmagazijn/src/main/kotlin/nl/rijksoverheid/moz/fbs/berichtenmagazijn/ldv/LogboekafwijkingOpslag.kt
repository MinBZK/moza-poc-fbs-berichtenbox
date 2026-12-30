package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import jakarta.transaction.Transactional
import jakarta.transaction.Transactional.TxType
import java.time.Clock
import java.time.Instant

/** [betreft] wijst de verwerking aan, zonder gegevens van een ontvanger. */
data class Logboekafwijking(val opgetredenOp: Instant, val soort: LogboekMeting.Waarschuwing, val betreft: String)

/** [afgehandeldOp] is leeg zolang het geval openstaat. */
data class BewaardeAfwijking(val id: Long, val afwijking: Logboekafwijking, val afgehandeldOp: Instant?)

/** Welk deel van de werklijst. De namen staan ook in de spec van de beheerportaal-API. */
enum class Afwijkingstatus(internal val voorwaarde: String, internal val tijdstip: String) {
    OPEN("afgehandeld_op IS NULL", "opgetreden_op"),
    AFGEHANDELD("afgehandeld_op IS NOT NULL", "afgehandeld_op"),
}

data class Afwijkingenpagina(val afwijkingen: List<BewaardeAfwijking>, val totaal: Long)

@ApplicationScoped
class LogboekafwijkingOpslag(private val entityManager: EntityManager, private val klok: Clock) {

    @Transactional(TxType.REQUIRES_NEW)
    fun bewaar(afwijking: Logboekafwijking) {
        entityManager.createNativeQuery("INSERT INTO logboekafwijkingen (opgetreden_op, soort, betreft) VALUES (?1, ?2, ?3)")
            .setParameter(1, afwijking.opgetredenOp)
            .setParameter(2, afwijking.soort.name)
            .setParameter(3, afwijking.betreft)
            .executeUpdate()
    }

    /** Wat het laatst optrad of werd afgehandeld eerst. */
    @Transactional
    fun lees(status: Afwijkingstatus, pagina: Int, paginagrootte: Int): Afwijkingenpagina {
        val totaal = entityManager.createNativeQuery("SELECT COUNT(*) FROM logboekafwijkingen WHERE ${status.voorwaarde}").singleResult as Number

        @Suppress("UNCHECKED_CAST")
        val rijen = entityManager.createNativeQuery(
            "SELECT $KOLOMMEN FROM logboekafwijkingen WHERE ${status.voorwaarde} ORDER BY ${status.tijdstip} DESC, id DESC",
        )
            .setFirstResult(Math.multiplyExact(pagina, paginagrootte))
            .setMaxResults(paginagrootte)
            .resultList as List<Array<Any?>>

        return Afwijkingenpagina(rijen.map(::afwijking), totaal.toLong())
    }

    @Transactional
    fun vind(id: Long): BewaardeAfwijking? {
        @Suppress("UNCHECKED_CAST")
        val rijen = entityManager.createNativeQuery("SELECT $KOLOMMEN FROM logboekafwijkingen WHERE id = ?1")
            .setParameter(1, id)
            .resultList as List<Array<Any?>>

        return rijen.singleOrNull()?.let(::afwijking)
    }

    /** `false` als het geval al afgehandeld was; het eerste tijdstip blijft dan staan. */
    @Transactional(TxType.REQUIRES_NEW)
    fun handelAf(id: Long): Boolean =
        entityManager.createNativeQuery("UPDATE logboekafwijkingen SET afgehandeld_op = ?1 WHERE id = ?2 AND afgehandeld_op IS NULL")
            .setParameter(1, klok.instant())
            .setParameter(2, id)
            .executeUpdate() > 0

    /** Een open geval blijft staan, hoe oud het ook is. */
    @Transactional(TxType.REQUIRES_NEW)
    fun verwijderAfgehandeldVoor(grens: Instant): Int =
        entityManager.createNativeQuery("DELETE FROM logboekafwijkingen WHERE afgehandeld_op < ?1").setParameter(1, grens).executeUpdate()

    private fun afwijking(rij: Array<Any?>) = BewaardeAfwijking(
        id = (rij[0] as Number).toLong(),
        afwijking = Logboekafwijking(
            opgetredenOp = rij[1] as Instant,
            soort = LogboekMeting.Waarschuwing.valueOf(rij[2] as String),
            betreft = rij[3] as String,
        ),
        afgehandeldOp = rij[4]?.let { it as Instant },
    )

    private companion object {
        const val KOLOMMEN = "id, opgetreden_op, soort, betreft, afgehandeld_op"
    }
}
