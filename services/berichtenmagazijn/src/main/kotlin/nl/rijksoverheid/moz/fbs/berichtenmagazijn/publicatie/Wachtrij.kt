package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import io.quarkus.narayana.jta.QuarkusTransaction
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import jakarta.transaction.Transactional
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerder
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerhandelingen
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Handelingsoort
import java.time.Clock
import java.time.Instant

enum class Wachtrijstatus {
    /** Mag gepubliceerd worden en is dat nog niet; ook tussen twee pogingen in. */
    WACHTEND,

    /** Definitief mislukt: het magazijn probeert het niet opnieuw. */
    MISLUKT,
}

/**
 * Eén aanmelding, zonder iets over het bericht, de ontvanger of de foutmelding. [id] is het nummer van
 * de rij in de outbox, waarmee een beheerder met toegang tot de database verder kan zoeken.
 */
data class WachtendeAanmelding(
    val id: Long,
    val doel: String,
    val wachtSinds: Instant,
    val pogingen: Int,
    val volgendePoging: Instant,
    val oorzaak: Mislukoorzaak?,
    val httpStatus: Int?,
)

data class AantalPerDoel(val doel: String, val aantal: Long)

/** [perDoel] telt over alle pagina's, op volgorde van naam. */
data class Wachtrijpagina(val aanmeldingen: List<WachtendeAanmelding>, val perDoel: List<AantalPerDoel>) {
    val totaal: Long get() = perDoel.sumOf { it.aantal }
}

/**
 * Leest en bedient de outbox voor het beheerportaal. Dezelfde afbakening als [PublicatieAchterstand], zodat het
 * scherm en het dashboard hetzelfde aantal tonen: een bericht dat pas later gepubliceerd mag worden,
 * wacht niet, en een mislukte aanmelding van een verwijderd bericht vraagt niets meer van een beheerder.
 */
@ApplicationScoped
class Wachtrij(
    private val entityManager: EntityManager,
    private val handelingen: Beheerhandelingen,
    private val config: PublicatieConfig,
    private val klok: Clock,
) {

    @Transactional
    fun lees(status: Wachtrijstatus, pagina: Int, paginagrootte: Int): Wachtrijpagina {
        // Wachtend: de oudste eerst, die wijst de storing aan. Mislukt: de laatste mislukking eerst, en niet
        // het laatst aangeleverde bericht, want publiceren kan weken na het aanleveren zijn. De volgorde is
        // die van idx_deliveries_mislukt.
        val (filter, volgorde) = when (status) {
            Wachtrijstatus.WACHTEND -> "d.status = 'TE_PUBLICEREN' AND b.publicatietijdstip <= now()" to "wacht_sinds, d.id"
            Wachtrijstatus.MISLUKT -> MISLUKT to "d.volgende_poging DESC, d.id DESC"
        }

        @Suppress("UNCHECKED_CAST")
        val aantallen = entityManager
            .createNativeQuery("SELECT d.doel, COUNT(*) $VAN WHERE $filter GROUP BY d.doel ORDER BY d.doel")
            .resultList as List<Array<Any?>>

        @Suppress("UNCHECKED_CAST")
        val rijen = entityManager
            .createNativeQuery(
                """
                SELECT d.id, d.doel, ${PublicatieAchterstand.MOCHT_SINDS} AS wacht_sinds,
                       d.pogingen, d.volgende_poging, d.laatste_oorzaak, d.laatste_http_status
                $VAN
                WHERE $filter
                ORDER BY $volgorde
                """.trimIndent(),
            )
            .setFirstResult(Math.multiplyExact(pagina, paginagrootte))
            .setMaxResults(paginagrootte)
            .resultList as List<Array<Any?>>

        return Wachtrijpagina(rijen.map(::aanmelding), aantallen.map { AantalPerDoel(it[0] as String, (it[1] as Number).toLong()) })
    }

    /** Of het magazijn [doel] kent: uit de instellingen, of van een aanmelding aan een bestemming die daar niet meer in staat. */
    @Transactional
    fun kent(doel: Publicatiedoel): Boolean = doel.key in config.downstreams() ||
        entityManager.createNativeQuery("SELECT 1 FROM publicatie_deliveries WHERE doel = ?1 LIMIT 1").setParameter(1, doel.key).resultList.isNotEmpty()

    /**
     * Zet alle definitief mislukte aanmeldingen voor [doel] terug in de wachtrij, met een volle nieuwe reeks
     * pogingen; het resultaat is hoeveel dat er waren. Die van een verwijderd bericht blijven staan: zo'n bericht
     * hoort niet alsnog aangemeld te worden. De laatste fout blijft tot de volgende poging te zien.
     *
     * Ze gaan in porties van een halve pollronde: de poller neemt wie het eerst aan de beurt was, over alle
     * bestemmingen heen, dus na een grote storing zou een nieuw bericht anders achter de hele groep aansluiten.
     */
    fun biedOpnieuwAan(beheerder: Beheerder, doel: Publicatiedoel): Int =
        handelingen.voerUit(beheerder, Handelingsoort.AANMELDINGEN_OPNIEUW_AANGEBODEN, { "$it voor ${doel.key}" }, vooraf = doel.key) {
            // De commit hoort binnen de handeling: mislukt die, dan mag het spoor niet "geslaagd" zeggen.
            QuarkusTransaction.requiringNew().call { zetTerug(doel) }
        }

    private fun zetTerug(doel: Publicatiedoel): Int = entityManager.createNativeQuery(
        """
        WITH mislukt AS (
            SELECT d.id, (row_number() OVER (ORDER BY d.id) - 1) / CAST(?3 AS INTEGER) AS portie
            $VAN
            WHERE $MISLUKT AND d.doel = ?2
        )
        UPDATE publicatie_deliveries d
           SET status = 'TE_PUBLICEREN', pogingen = 0,
               volgende_poging = CAST(?1 AS TIMESTAMPTZ) + m.portie * CAST(?4 AS DOUBLE PRECISION) * INTERVAL '1 second'
          FROM mislukt m
         WHERE m.id = d.id
           AND d.status = 'MISLUKT'
        """.trimIndent(),
    )
        .setParameter(1, klok.instant())
        .setParameter(2, doel.key)
        .setParameter(3, maxOf(1, config.batchGrootte() / 2))
        .setParameter(4, config.polling().interval().toMillis() / MILLIS_PER_SECONDE)
        .executeUpdate()

    private fun aanmelding(rij: Array<Any?>) = WachtendeAanmelding(
        id = (rij[0] as Number).toLong(),
        doel = rij[1] as String,
        wachtSinds = rij[2] as Instant,
        pogingen = (rij[3] as Number).toInt(),
        volgendePoging = rij[4] as Instant,
        oorzaak = rij[5]?.let { Mislukoorzaak.valueOf(it as String) },
        httpStatus = rij[6]?.let { (it as Number).toInt() },
    )

    private companion object {
        const val VAN = "FROM publicatie_deliveries d JOIN berichten b ON b.id = d.bericht_db_id"
        const val MISLUKT = "d.status = 'MISLUKT' AND b.verwijderd_op IS NULL"
        const val MILLIS_PER_SECONDE = 1000.0
    }
}
