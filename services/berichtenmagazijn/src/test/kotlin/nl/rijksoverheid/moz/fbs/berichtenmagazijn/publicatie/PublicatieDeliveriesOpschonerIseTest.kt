package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.quarkus.narayana.jta.QuarkusTransactionException
import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.sql.SQLException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * Borgt het ISE-onderscheid in [PublicatieDeliveriesOpschoner.verwijderTerminaleRijen]:
 *
 *  - **shutdown-window** (`entityManager.isOpen == false`): geen ERROR/WARN, alleen
 *    INFO. Een graceful shutdown waarbij de scheduler-trigger nog vuurt is normaal
 *    lifecycle-gedrag — niet pageworthy.
 *  - **steady-state** (`entityManager.isOpen == true`): ERROR, want een onverwachte
 *    transactiestate verdient inspectie en moet ops-alerts triggeren (WARN
 *    blijft in veel ops-stacks stil).
 *  - **`isOpen` zelf gooit ISE**: defensief afgevangen → behandeld als gesloten EM
 *    (INFO-pad). Voorkomt dat een al-disposed EM een secundaire fout produceert
 *    die de oorspronkelijke ISE maskeert.
 *
 * Een refactor die de `if (emOpen)`-tak inverteert maakt deploys luidruchtig
 * (ERROR-spam tijdens normale shutdown) zonder dat een test failt — daarom dit
 * mock-based pin-contract.
 */
class PublicatieDeliveriesOpschonerIseTest {

    private val entityManager = mockk<EntityManager>()
    private val registry = SimpleMeterRegistry()
    private var nu = Instant.ofEpochSecond(START)

    private val clock = object : Clock() {
        override fun instant(): Instant = nu
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }

    private val opschoner = PublicatieDeliveriesOpschoner(entityManager, OpschonenMeting(registry, clock))

    private val julLogger: Logger = Logger.getLogger(PublicatieDeliveriesOpschoner::class.java.name)
    private val records = mutableListOf<LogRecord>()
    private val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            records.add(record)
        }
        override fun flush() {}
        override fun close() {}
    }

    @BeforeEach
    fun installHandler() {
        julLogger.addHandler(handler)
        julLogger.level = Level.ALL
        records.clear()
    }

    @AfterEach
    fun removeHandler() {
        julLogger.removeHandler(handler)
    }

    private fun rondeMetIse() = opschoner.verwijderTerminaleRijen { throw IllegalStateException("EM closed") }

    private fun fouten() = registry.get("fbs.publicatie.opschonen.fouten").counter().count()

    private fun laatsteRonde() = registry.get("fbs.publicatie.opschonen.laatste.ronde").gauge().value().toLong()

    private fun laatsteGeslaagdeRonde() =
        registry.get("fbs.publicatie.opschonen.laatste.geslaagde.ronde").gauge().value().toLong()

    @Test
    fun `zonder ronde staan de tijdstippen op nul`() {
        assertEquals(0, laatsteRonde())
        assertEquals(0, laatsteGeslaagdeRonde())
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 25])
    fun `een geslaagde ronde telt niet als fout, ook niet zonder rijen`(verwijderd: Int) {
        opschoner.verwijderTerminaleRijen { verwijderd }

        assertEquals(0.0, fouten())
        assertEquals(START, laatsteRonde())
        assertEquals(START, laatsteGeslaagdeRonde())
        assertEquals(if (verwijderd == 0) 0 else 1, records.count { it.level == Level.INFO })
    }

    // Een mislukte commit komt als QuarkusTransactionException, dus ná de DELETE zelf.
    @ParameterizedTest
    @MethodSource("databasefouten")
    fun `elke mislukte ronde telt en geeft een ERROR`(fout: RuntimeException) {
        every { entityManager.isOpen } returns true

        repeat(2) { opschoner.verwijderTerminaleRijen { throw fout } }

        assertEquals(2.0, fouten())
        assertEquals(2, records.count { it.level == Level.SEVERE })
    }

    // De melding vergelijkt de twee tijdstippen: ongelijk is een mislukte laatste ronde, gelijk een herstel.
    @ParameterizedTest
    @MethodSource("databasefouten")
    fun `een mislukte ronde laat de laatste geslaagde staan, tot er weer een slaagt`(fout: RuntimeException) {
        every { entityManager.isOpen } returns true

        opschoner.verwijderTerminaleRijen { 1 }

        nu = Instant.ofEpochSecond(START + 60)
        opschoner.verwijderTerminaleRijen { throw fout }

        assertEquals(START + 60, laatsteRonde())
        assertEquals(START, laatsteGeslaagdeRonde())

        nu = Instant.ofEpochSecond(START + 120)
        opschoner.verwijderTerminaleRijen { 0 }

        assertEquals(START + 120, laatsteRonde())
        assertEquals(START + 120, laatsteGeslaagdeRonde())
    }

    // Een databasemelding kan de rij citeren, met een BSN erin. De driverinstelling die dat uitzet, mag
    // niet het enige zijn dat hem uit de log houdt.
    @ParameterizedTest
    @MethodSource("databasefouten")
    fun `de melding van de fout blijft uit de log, het type niet`(fout: RuntimeException) {
        every { entityManager.isOpen } returns true

        opschoner.verwijderTerminaleRijen { throw fout }

        val record = records.single { it.level == Level.SEVERE }
        val spoor = record.thrown.stackTraceToString()

        assertFalse(BSN in spoor || BSN in record.message, spoor)
        assertTrue(fout.javaClass.name in spoor, spoor)
    }

    @Test
    fun `een programmeerfout telt en gaat door naar de scheduler`() {
        assertThrows<IllegalArgumentException> {
            opschoner.verwijderTerminaleRijen { throw IllegalArgumentException("programmeerfout") }
        }

        assertEquals(1.0, fouten())
        assertEquals(START, laatsteRonde())
        assertEquals(0, laatsteGeslaagdeRonde())
    }

    @Test
    fun `ISE met gesloten EntityManager logt INFO geen ERROR`() {
        every { entityManager.isOpen } returns false

        rondeMetIse()

        val errorRecords = records.filter { it.level == Level.SEVERE }
        assertTrue(errorRecords.isEmpty(), "verwacht GEEN error bij shutdown — gevonden: $errorRecords")

        assertEquals(0.0, fouten(), "een shutdown is geen mislukte ronde")
        assertEquals(0, laatsteRonde(), "een overgeslagen ronde is geen ronde")

        val infoRecords = records.filter { it.level == Level.INFO }
        assertEquals(1, infoRecords.size, "verwacht 1 info-regel — gevonden: ${infoRecords.map { it.message }}")
        assertTrue(
            infoRecords.first().message.contains("EntityManager gesloten"),
            "info-message moet shutdown-context expliciet noemen — gevonden: ${infoRecords.first().message}",
        )
    }

    @Test
    fun `ISE met open EntityManager logt ERROR met inspectie-prompt`() {
        every { entityManager.isOpen } returns true

        rondeMetIse()

        val errorRecords = records.filter { it.level == Level.SEVERE }
        assertEquals(1, errorRecords.size, "verwacht 1 error voor steady-state ISE — gevonden: ${errorRecords.map { it.message }}")
        assertTrue(
            errorRecords.first().message.contains("buiten shutdown-window"),
            "error-message moet aangeven dat dit géén shutdown is — gevonden: ${errorRecords.first().message}",
        )
        assertEquals(1.0, fouten())
    }

    @Test
    fun `isOpen die zelf ISE gooit valt terug op shutdown-pad`() {
        every { entityManager.isOpen } throws IllegalStateException("disposed EM")

        rondeMetIse()

        val errorRecords = records.filter { it.level == Level.SEVERE }
        assertTrue(
            errorRecords.isEmpty(),
            "isOpen-ISE moet behandeld worden als gesloten EM (geen ERROR) — gevonden: $errorRecords",
        )
        val infoRecords = records.filter { it.level == Level.INFO }
        assertEquals(1, infoRecords.size, "verwacht 1 info bij dubbele ISE — gevonden: $infoRecords")
    }

    companion object {
        private const val BSN = "999993653"
        private const val START = 1_790_000_000L

        @JvmStatic
        fun databasefouten(): List<RuntimeException> = listOf(
            PersistenceException("rij van $BSN", SQLException("rij van $BSN")),
            QuarkusTransactionException(IllegalStateException("commit van $BSN mislukt")),
            IllegalStateException("transactie van $BSN"),
        )
    }
}
