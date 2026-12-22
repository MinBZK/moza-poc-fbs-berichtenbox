package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtRepository
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Integratietest tegen Postgres voor de V2-cleanup view + [PublicatieDeliveriesOpschoner].
 *
 * Borgt:
 *  - `publicatie_deliveries_oud` retourneert alleen `GEPUBLICEERD`-rijen ouder
 *    dan 30 dagen — niet `MISLUKT`, niet recente.
 *  - De opschoner verwijdert die rijen daadwerkelijk en laat andere statussen
 *    intact (forensisch onderzoek vereist behoud van `MISLUKT`).
 *  - Outbox groeit niet onbeperkt onder normale werking.
 */
@QuarkusTest
@TestProfile(SoloDownstreamProfile::class)
class PublicatieDeliveriesOpschonerIntegrationTest {

    @Inject
    lateinit var opschoner: PublicatieDeliveriesOpschoner

    @Inject
    lateinit var berichten: BerichtRepository

    @Inject
    lateinit var deliveries: PublicatieDeliveryRepository

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    lateinit var registry: MeterRegistry

    @BeforeEach
    fun clean() {
        QuarkusTransaction.requiringNew().run {
            deliveries.deleteAll()
            berichten.deleteAll()
        }
    }

    private fun fouten(): Double = registry.get("fbs.publicatie.opschonen.fouten").counter().count()

    private fun tijdstip(naam: String): Double = registry.get("fbs.publicatie.opschonen.$naam").gauge().value()

    private fun voerUit(vararg sql: String) = QuarkusTransaction.requiringNew().run {
        sql.forEach { entityManager.createNativeQuery(it).executeUpdate() }
    }

    private fun maakBerichtMet(): Long {
        val nu = Instant.now()
        val b = Bericht(
            berichtId = UUID.randomUUID(),
            afzender = Oin("00000001003214345000"),
            ontvanger = Bsn("999993653"),
            onderwerp = "X", inhoud = "x",
            tijdstipOntvangst = nu, publicatietijdstip = nu,
        )
        return QuarkusTransaction.requiringNew().call {
            berichten.save(b)
            berichten.findDbIdByBerichtId(b.berichtId)
                ?: error("db-id niet gevonden voor zojuist opgeslagen bericht ${b.berichtId}")
        }
    }

    private fun insertDelivery(
        berichtDbId: Long,
        doel: String,
        status: String,
        gepubliceerdOp: Instant?,
    ) {
        QuarkusTransaction.requiringNew().run {
            entityManager.createNativeQuery(
                """
                INSERT INTO publicatie_deliveries
                  (bericht_db_id, doel, status, pogingen, volgende_poging, gepubliceerd_op, aangemaakt_op)
                VALUES (?, ?, ?, 0, ?, ?, ?)
                """.trimIndent(),
            )
                .setParameter(1, berichtDbId)
                .setParameter(2, doel)
                .setParameter(3, status)
                .setParameter(4, Instant.now())
                .setParameter(5, gepubliceerdOp)
                .setParameter(6, Instant.now())
                .executeUpdate()
        }
    }

    @Test
    fun `view markeert alleen GEPUBLICEERD ouder dan 30 dagen`() {
        val berichtDbId = maakBerichtMet()
        val oud = Instant.now().minus(31, ChronoUnit.DAYS)
        val recent = Instant.now().minus(1, ChronoUnit.DAYS)

        insertDelivery(berichtDbId, "oud-gepubliceerd", "GEPUBLICEERD", oud)
        insertDelivery(berichtDbId, "nieuw-gepubliceerd", "GEPUBLICEERD", recent)
        insertDelivery(berichtDbId, "oud-mislukt", "MISLUKT", null)

        val viewResultaat = QuarkusTransaction.requiringNew().call {
            entityManager.createNativeQuery(
                "SELECT doel FROM publicatie_deliveries_oud",
            ).resultList.map { it.toString() }.toSet()
        }
        assertEquals(setOf("oud-gepubliceerd"), viewResultaat)
    }

    @Test
    fun `opschoner verwijdert oude GEPUBLICEERD en laat MISLUKT en recente staan`() {
        val berichtDbId = maakBerichtMet()
        val oud = Instant.now().minus(31, ChronoUnit.DAYS)
        val recent = Instant.now().minus(1, ChronoUnit.DAYS)

        insertDelivery(berichtDbId, "oud-gepubliceerd", "GEPUBLICEERD", oud)
        insertDelivery(berichtDbId, "nieuw-gepubliceerd", "GEPUBLICEERD", recent)
        insertDelivery(berichtDbId, "oud-mislukt", "MISLUKT", null)

        val foutenVoor = fouten()

        opschoner.verwijderTerminaleRijen()

        assertEquals(foutenVoor, fouten())

        val resterend = QuarkusTransaction.requiringNew().call {
            entityManager.createNativeQuery("SELECT doel FROM publicatie_deliveries")
                .resultList.map { it.toString() }.toSet()
        }

        assertTrue("oud-gepubliceerd" !in resterend, "oude GEPUBLICEERD-rij moest weg zijn: $resterend")
        assertTrue("nieuw-gepubliceerd" in resterend, "recente rij moet blijven")
        assertTrue("oud-mislukt" in resterend, "MISLUKT moet altijd blijven (forensisch)")
    }

    @Test
    fun `opschoner is no-op als view leeg is`() {
        // De opschoner vangt databasefouten zelf af; alleen de meting verraadt een mislukte ronde.
        val foutenVoor = fouten()
        val start = Instant.now().epochSecond

        opschoner.verwijderTerminaleRijen()

        assertEquals(foutenVoor, fouten())
        assertTrue(tijdstip("laatste.geslaagde.ronde") >= start)
        assertEquals(tijdstip("laatste.ronde"), tijdstip("laatste.geslaagde.ronde"))
    }

    // Een uitgestelde trigger faalt pas bij de commit, dus nadat de DELETE zelf slaagde.
    @Test
    fun `een commit die de database weigert telt als mislukte ronde`() {
        insertDelivery(maakBerichtMet(), "oud", "GEPUBLICEERD", Instant.now().minus(31, ChronoUnit.DAYS))
        val foutenVoor = fouten()
        val geslaagdVoor = tijdstip("laatste.geslaagde.ronde")

        // Het tijdstip telt hele seconden; binnen dezelfde seconde ziet de vergelijking onderaan niets.
        while (Instant.now().epochSecond.toDouble() <= geslaagdVoor) Thread.sleep(20)

        try {
            voerUit(
                "CREATE FUNCTION weiger_commit() RETURNS trigger LANGUAGE plpgsql " +
                    "AS 'BEGIN RAISE EXCEPTION ''commit geweigerd''; END'",
                "CREATE CONSTRAINT TRIGGER weiger_commit AFTER DELETE ON publicatie_deliveries " +
                    "DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION weiger_commit()",
            )

            opschoner.verwijderTerminaleRijen()
        } finally {
            voerUit(
                "DROP TRIGGER IF EXISTS weiger_commit ON publicatie_deliveries",
                "DROP FUNCTION IF EXISTS weiger_commit()",
            )
        }

        assertEquals(foutenVoor + 1, fouten())
        assertEquals(geslaagdVoor, tijdstip("laatste.geslaagde.ronde"))
    }
}
