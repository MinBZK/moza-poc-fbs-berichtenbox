package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.runtime.Startup
import io.quarkus.scheduler.Scheduled
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.eclipse.microprofile.config.ConfigProvider
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Het opruimen van afgehandelde gevallen, tegen de echte database. */
@QuarkusTest
class LogboekafwijkingOpschonerTest {

    @Inject
    lateinit var opslag: LogboekafwijkingOpslag

    @Inject
    lateinit var entityManager: EntityManager

    @BeforeEach
    @AfterEach
    fun leeg() = QuarkusTransaction.requiringNew().run { entityManager.createNativeQuery("DELETE FROM logboekafwijkingen").executeUpdate() }

    private fun geval(betreft: String, afgehandeldOp: String?) = QuarkusTransaction.requiringNew().run {
        entityManager.createNativeQuery(
            "INSERT INTO logboekafwijkingen (opgetreden_op, soort, betreft, afgehandeld_op) " +
                "VALUES (?1, 'OPSLAG_ONZEKER', ?2, CAST(?3 AS TIMESTAMPTZ))",
        ).setParameter(1, LANG_GELEDEN).setParameter(2, betreft).setParameter(3, afgehandeldOp).executeUpdate()
    }

    private fun betreft(status: Afwijkingstatus) = opslag.lees(status, 0, 10).afwijkingen.map { it.afwijking.betreft }

    private fun ruimOp(bewaartermijn: String = "P1Y") =
        LogboekafwijkingOpschoner(opslag, Clock.fixed(NU, ZoneOffset.UTC), bewaartermijn).ruimOp()

    @Test
    fun `een jaar na het afhandelen verdwijnt een geval, en geen seconde eerder`() {
        geval("weg", "2026-12-30T03:44:59Z")
        geval("ook weg", "2026-01-01T00:00:00Z")
        geval("blijft", "2026-12-30T03:45:00Z")
        geval("nieuw", "2027-12-30T03:45:00Z")

        ruimOp()

        assertEquals(listOf("nieuw", "blijft"), betreft(Afwijkingstatus.AFGEHANDELD))
    }

    @Test
    fun `een open geval blijft staan, hoe oud ook`() {
        geval("open", null)

        ruimOp()

        assertEquals(listOf("open"), betreft(Afwijkingstatus.OPEN))
    }

    @Test
    fun `een ronde zonder werk is ook in de log te zien`() {
        val log = Logvanger().use {
            ruimOp()
            it.tekst()
        }

        assertTrue("0 afgehandelde logboekafwijkingen verwijderd" in log, log)
        assertEquals(emptyList<String>(), betreft(Afwijkingstatus.AFGEHANDELD))
    }

    @ParameterizedTest
    @ValueSource(strings = ["P0D", "-P1Y", "1Y", "P1Y-", "een jaar"])
    fun `een ongeldige bewaartermijn wordt geweigerd, met de naam van de instelling`(termijn: String) {
        val fout = assertThrows<IllegalArgumentException> { ruimOp(termijn) }

        assertTrue("retentie.logboekafwijkingen.bewaartermijn" in fout.message.orEmpty(), fout.message)
    }

    // Zonder `@Startup` valt een ongeldige termijn pas op bij de eerste nachtelijke ronde. De twee termijnen zijn
    // standaard gelijk, dus een verwisselde instelling valt alleen hier op.
    @Test
    fun `de opschoner ontstaat bij de start en leest zijn eigen instelling`() {
        val klasse = LogboekafwijkingOpschoner::class.java
        val instellingen = klasse.constructors.flatMap { it.parameters.toList() }.mapNotNull { it.getAnnotation(ConfigProperty::class.java)?.name }

        assertTrue(klasse.isAnnotationPresent(Startup::class.java))
        assertEquals(setOf("retentie.logboekafwijkingen.bewaartermijn"), instellingen.toSet())
    }

    @Test
    fun `de ingestelde bewaartermijn is een jaar, en gelijk aan die van het spoor`() {
        val config = ConfigProvider.getConfig()

        assertEquals("P1Y", config.getValue("retentie.logboekafwijkingen.bewaartermijn", String::class.java))
        assertEquals("P1Y", config.getValue("retentie.beheerhandelingen.bewaartermijn", String::class.java))
    }

    // De andere tests roepen het opruimen zelf aan; zonder deze valt een verdwenen planning niet op.
    @Test
    fun `het opruimen is gepland, en een ronde vervalt zolang de vorige nog loopt`() {
        val planning = LogboekafwijkingOpschoner::class.java.getDeclaredMethod("ruimOp").getAnnotation(Scheduled::class.java)

        assertEquals("{retentie.logboekafwijkingen.cron}", planning.cron)
        assertEquals(Scheduled.ConcurrentExecution.SKIP, planning.concurrentExecution)
    }

    private companion object {
        val NU: Instant = Instant.parse("2027-12-30T03:45:00Z")
        val LANG_GELEDEN: Instant = Instant.parse("2020-01-01T00:00:00Z")
    }
}
