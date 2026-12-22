package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import io.agroal.api.AgroalDataSource
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.sql.SQLException

@QuarkusTest
class DatabaseMetingIntegrationTest {

    @Inject
    lateinit var meting: DatabaseMeting

    @Inject
    lateinit var registry: MeterRegistry

    @Inject
    lateinit var dataSource: AgroalDataSource

    private fun voerUit(vararg sql: String) = dataSource.connection.use { connection ->
        connection.createStatement().use { statement -> sql.forEach(statement::execute) }
    }

    private fun waarde(naam: String, vararg labels: String): Double = registry.get(naam).tags(*labels).gauge().value()

    @AfterEach
    fun herstel() {
        voerUit("ALTER ROLE CURRENT_USER CONNECTION LIMIT -1", "DROP TABLE IF EXISTS proef_omvang")
        meting.meet()
    }

    @Test
    fun `de eigen connection telt mee, voor de rol en voor de server`() {
        meting.meet()

        val rol = waarde("fbs.database.connections", "grens", "rol")
        val server = waarde("fbs.database.connections", "grens", "server")

        assertTrue(rol >= 1, "rol=$rol")
        assertTrue(server >= rol, "server=$server hoort minstens rol=$rol te zijn")
    }

    @Test
    fun `een rol met een eigen limiet heeft die als maximum`() {
        voerUit("ALTER ROLE CURRENT_USER CONNECTION LIMIT 37")

        meting.meet()

        assertEquals(37.0, waarde("fbs.database.connections.maximum", "grens", "rol"))
        assertTrue(waarde("fbs.database.connections.maximum", "grens", "server") > 37)
    }

    // Zonder eigen limiet begrenst de server de rol; -1 als maximum zou de alertregel onzin laten delen.
    @Test
    fun `een rol zonder limiet krijgt het maximum van de server`() {
        meting.meet()

        val server = waarde("fbs.database.connections.maximum", "grens", "server")

        assertTrue(server > 0, "server=$server")
        assertEquals(server, waarde("fbs.database.connections.maximum", "grens", "rol"))
    }

    @Test
    fun `elke tabel telt onder haar eigen naam, een onbekende onder overig`() {
        meting.meet()

        val berichten = waarde("fbs.database.omvang.bytes", "tabel", "berichten")
        val overig = waarde("fbs.database.omvang.bytes", "tabel", "overig")

        voerUit("CREATE TABLE proef_omvang AS SELECT repeat('x', 1000) AS vulling FROM generate_series(1, 1000)")
        meting.meet()

        assertTrue(berichten > 0, "berichten=$berichten")
        assertTrue(waarde("fbs.database.omvang.bytes", "tabel", "overig") >= overig + 1_000_000)
        assertEquals(berichten, waarde("fbs.database.omvang.bytes", "tabel", "berichten"))
        assertEquals(
            DatabaseMeting.TABELLEN + DatabaseMeting.OVERIG,
            registry.find("fbs.database.omvang.bytes").gauges().map { it.id.getTag("tabel") }.toSet(),
        )
    }

    @Test
    fun `een storing zet bereikbaar op 0 en laat de vorige waarden staan`() {
        meting.meet()
        val maximum = waarde("fbs.database.connections.maximum", "grens", "server")

        repeat(2) { meting.meet { throw SQLException("Sorry, acquisition timeout!") } }

        assertEquals(0.0, waarde("fbs.database.bereikbaar"))
        assertEquals(maximum, waarde("fbs.database.connections.maximum", "grens", "server"))

        meting.meet()

        assertEquals(1.0, waarde("fbs.database.bereikbaar"))
    }

    // De message komt van de driver en kan van alles citeren; type en SQLState wijzen de oorzaak aan.
    @Test
    fun `een storing komt in de log met de SQLState, zonder de message van de driver`() {
        meting.meet()

        val tekst = Logvanger().use { log ->
            repeat(2) { meting.meet { throw SQLException("citaat van de driver", "08001") } }
            log.tekst()
        }

        assertTrue("java.sql.SQLException (SQLState=08001)" in tekst, tekst)
        assertFalse("citaat van de driver" in tekst, tekst)
    }

    @Test
    fun `het aantal rijen komt uit de statistiek van de eigen tabel`() {
        val stand = { berichten: Long, bijlagen: Long ->
            DatabaseMeting.Stand(
                emptyMap(),
                listOf(DatabaseMeting.Tabel("berichten", 1, berichten), DatabaseMeting.Tabel("bijlagen", 1, bijlagen)),
            )
        }

        meting.meet { stand(12, 5) }

        assertEquals(12.0, waarde("fbs.database.rijen", "tabel", "berichten"))
        assertEquals(5.0, waarde("fbs.database.rijen", "tabel", "bijlagen"))
    }

    @Test
    fun `de query leest de statistiek van PostgreSQL`() {
        voerUit("CREATE TABLE proef_omvang AS SELECT generate_series(1, 250) AS nummer", "ANALYZE proef_omvang")

        assertEquals(250, meting.lees().tabellen.single { it.naam == "proef_omvang" }.rijen)
    }

    @Test
    fun `de pool meldt zijn maximum met hetzelfde label als de meters van Agroal`() {
        assertEquals(
            dataSource.configuration.connectionPoolConfiguration().maxSize().toDouble(),
            waarde("fbs.database.pool.maximum", "datasource", "default"),
        )
    }

    private fun bewerkingen(herkomst: String): Long =
        registry.get("fbs.database.bewerking").tag("herkomst", herkomst).timer().count()

    @Test
    fun `een verzoek telt als bewerking van een verzoek`() {
        val voor = bewerkingen("verzoek")

        given().header("X-Ontvanger", "BSN:999993653").`when`().get("/api/v1/berichten").then().statusCode(200)

        assertTrue(bewerkingen("verzoek") > voor)
    }

    @Test
    fun `werk buiten een verzoek telt als achtergrond, met de tijd dat de connection vast was`() {
        val verzoekVoor = bewerkingen("verzoek")
        val achtergrondVoor = bewerkingen("achtergrond")

        voerUit("SELECT pg_sleep(0.2)")

        assertEquals(verzoekVoor, bewerkingen("verzoek"))
        assertTrue(bewerkingen("achtergrond") > achtergrondVoor)
        assertTrue(registry.get("fbs.database.bewerking").tag("herkomst", "achtergrond").timer().max(MILLISECONDEN) >= 200)
    }

    private companion object {
        val MILLISECONDEN = java.util.concurrent.TimeUnit.MILLISECONDS
    }
}
