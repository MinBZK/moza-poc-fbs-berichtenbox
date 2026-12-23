package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import io.agroal.api.AgroalDataSource
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.sql.DriverManager
import java.sql.SQLException
import java.time.Duration
import java.util.Properties

@QuarkusTest
class DatabaseMetingIntegrationTest {

    @Inject
    lateinit var meting: DatabaseMeting

    @Inject
    lateinit var registry: MeterRegistry

    @Inject
    lateinit var dataSource: AgroalDataSource

    @ConfigProperty(name = "quarkus.datasource.jdbc.url")
    lateinit var url: String

    @ConfigProperty(name = "magazijn.database.meting.interval")
    lateinit var interval: Duration

    private fun voerUit(vararg sql: String) = dataSource.connection.use { connection ->
        connection.createStatement().use { statement -> sql.forEach(statement::execute) }
    }

    private fun waarde(naam: String, vararg labels: String): Double = registry.get(naam).tags(*labels).gauge().value()

    @AfterEach
    fun herstel() {
        voerUit(
            "ALTER ROLE CURRENT_USER CONNECTION LIMIT -1",
            "DROP TABLE IF EXISTS proef_omvang",
            "DROP ROLE IF EXISTS $ANDERE_ROL",
        )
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

    private fun getal(sql: String): Double = dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rij ->
                rij.next()
                rij.getDouble(1)
            }
        }
    }

    @Test
    fun `een andere rol telt alleen mee voor de server`() {
        voerUit("CREATE ROLE $ANDERE_ROL LOGIN PASSWORD '$ANDERE_ROL'")

        DriverManager.getConnection(url, ANDERE_ROL, ANDERE_ROL).use {
            // De pool kan tussen twee tellingen een connection openen of sluiten; dan nog eens.
            val gelijk = (1..POGINGEN).any {
                meting.meet()

                val verschil = waarde("fbs.database.connections", "grens", "server") -
                    waarde("fbs.database.connections", "grens", "rol")

                verschil == 1.0 && waarde("fbs.database.connections", "grens", "server") == getal(CLIENTS)
            }

            assertTrue(gelijk, "server hoort één meer te zijn dan rol, zonder achtergrondprocessen")
        }
    }

    @Test
    fun `het maximum van de server telt de gereserveerde plaatsen niet mee`() {
        meting.meet()

        val gereserveerd = getal("SHOW superuser_reserved_connections") + getal("SHOW reserved_connections")

        assertTrue(gereserveerd > 0, "zonder reservering toetst dit niets")
        assertEquals(
            getal("SHOW max_connections") - gereserveerd,
            waarde("fbs.database.connections.maximum", "grens", "server"),
        )
    }

    @Test
    fun `een limiet boven die van de server is niet haalbaar`() {
        voerUit("ALTER ROLE CURRENT_USER CONNECTION LIMIT 100000")

        meting.meet()

        assertEquals(
            waarde("fbs.database.connections.maximum", "grens", "server"),
            waarde("fbs.database.connections.maximum", "grens", "rol"),
        )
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
    fun `een storing zet bereikbaar op 0, zonder oud aantal connections`() {
        meting.meet()
        val omvang = waarde("fbs.database.omvang.bytes", "tabel", "berichten")

        // Ook een fout die geen SQLException is.
        listOf(SQLException("Sorry, acquisition timeout!"), IllegalStateException("test")).forEach { fout ->
            meting.meet { throw fout }

            assertEquals(0.0, waarde("fbs.database.bereikbaar"))
            assertTrue(waarde("fbs.database.connections", "grens", "rol").isNaN())
            assertEquals(omvang, waarde("fbs.database.omvang.bytes", "tabel", "berichten"))

            meting.meet()

            assertEquals(1.0, waarde("fbs.database.bereikbaar"))
            assertTrue(waarde("fbs.database.connections", "grens", "rol") >= 1)
        }
    }

    // De database antwoordt gewoon; alleen de omvang van de tabel op slot is niet te lezen.
    @Test
    fun `een lock op een tabel is geen onbereikbare database`() {
        meting.meet()
        val omvang = waarde("fbs.database.omvang.bytes", "tabel", "berichten")

        val tekst = dataSource.connection.use { connection ->
            connection.autoCommit = false

            try {
                connection.createStatement().use { it.execute("LOCK TABLE berichten IN ACCESS EXCLUSIVE MODE") }

                Logvanger().use { log ->
                    meting.meet()
                    log.tekst()
                }
            } finally {
                connection.rollback()
                connection.autoCommit = true
            }
        }

        assertTrue("Omvang van de database niet gemeten" in tekst && "57014" in tekst, tekst)
        assertEquals(1.0, waarde("fbs.database.bereikbaar"))
        assertEquals(omvang, waarde("fbs.database.omvang.bytes", "tabel", "berichten"))
    }

    @Test
    fun `de leeftijd van de meting begint na elke meting opnieuw, ook als ze mislukt`() {
        listOf<() -> DatabaseMeting.Stand>({ meting.lees() }, { throw SQLException("test") }).forEach { lezer ->
            meting.meet()
            Thread.sleep(WACHT_MS)
            val leeftijd = waarde("fbs.database.meting.leeftijd.seconds")

            meting.meet(lezer)

            assertTrue(leeftijd >= WACHT_MS / 1_000.0, "leeftijd=$leeftijd")
            assertTrue(waarde("fbs.database.meting.leeftijd.seconds") < leeftijd)
        }
    }

    // Zonder eigen grens wacht de meting zo lang als de timeout van de pool, en die is veel ruimer.
    @Test
    fun `een server die niet antwoordt, houdt de meting niet vast`() {
        val start = System.nanoTime()

        assertThrows(SQLException::class.java) {
            dataSource.connection.use { connection ->
                connection.begrensd(Duration.ofMillis(200)) {
                    connection.createStatement().use { it.execute("SELECT pg_sleep(10)") }
                }
            }
        }

        assertTrue(Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(5))
    }

    // Een lock laat de tweede query wachten. Met een verbroken connection is dat geen kwestie van omvang meer.
    @Test
    fun `de meting zelf houdt zich aan de grens`() {
        val start = System.nanoTime()

        dataSource.connection.use { connection ->
            connection.autoCommit = false

            try {
                connection.createStatement().use { it.execute("LOCK TABLE berichten IN ACCESS EXCLUSIVE MODE") }

                assertThrows(SQLException::class.java) { meting.lees(Duration.ofMillis(200)) }
            } finally {
                connection.rollback()
                connection.autoCommit = true
            }
        }

        assertTrue(Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(3))
    }

    // Een server die de connection aanneemt en dan zwijgt: zonder `loginTimeout` wacht de driver eindeloos,
    // want de acquisition-timeout van de pool telt voor het openen niet.
    @Test
    fun `een nieuwe connection wacht niet eindeloos op een zwijgende server`() {
        ServerSocket(0).use { zwijger ->
            // Faalt het openen al vóór er een socket is, dan hoort `accept` niet eindeloos te wachten.
            zwijger.soTimeout = 2_000

            // Zonder TLS, want op het antwoord daarop heeft de driver al een eigen timeout.
            val adres = "jdbc:postgresql://localhost:${zwijger.localPort}/x?sslmode=disable"

            assertTimeoutPreemptively(Duration.ofSeconds(20)) {
                assertThrows(SQLException::class.java) {
                    DriverManager.getConnection(adres, driverEigenschappen())
                }
            }

            // Een poging die blijft hangen, houdt haar socket open; dan loopt dit lezen op de timeout.
            zwijger.accept().use { poging ->
                poging.soTimeout = 2_000

                assertDoesNotThrow { poging.getInputStream().readAllBytes() }
            }
        }
    }

    @Test
    fun `de grens op het wachten blijft niet op de connection staan`() {
        dataSource.connection.use { connection ->
            val voor = connection.networkTimeout

            assertEquals(7_000, connection.begrensd(Duration.ofSeconds(7)) { connection.networkTimeout })
            assertEquals(voor, connection.networkTimeout)
        }
    }

    // Meer verbroken connections dan de pool plaatsen heeft: elke plek hoort weer vrij te komen.
    @Test
    fun `een verbroken connection kost geen plek in de pool`() {
        val plaatsen = dataSource.configuration.connectionPoolConfiguration().maxSize()

        repeat(plaatsen + 2) {
            assertThrows(SQLException::class.java) { voerUit("SELECT pg_terminate_backend(pg_backend_pid())") }
        }

        assertTrue(meting.lees().connections.isNotEmpty())
    }

    // De message komt van de driver en kan van alles citeren; type en SQLState wijzen de oorzaak aan.
    @Test
    fun `een storing komt in de log met de SQLState, zonder de message van de driver`() {
        meting.meet()

        val (tekst, regels) = Logvanger().use { log ->
            repeat(3) { meting.meet { throw SQLException("citaat van de driver", "08001") } }
            meting.meet()
            log.tekst() to log.regels().filter { it.loggerName == DatabaseMeting::class.java.name }
        }

        // Alleen de eerste met de stack; daarna één korte regel per meting, en één bij herstel.
        assertEquals(listOf(true, false, false, false), regels.map { it.thrown != null }, tekst)
        assertTrue("weer bereikbaar" in regels.last().message, tekst)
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
        voerUit("CREATE TABLE proef_omvang AS SELECT generate_series(1, 250) AS nummer", TELLING_NU, "ANALYZE proef_omvang")

        assertEquals(250, rijenInProef())

        // Zo staat de lopende telling er ook bij na een crash van PostgreSQL.
        voerUit("SELECT pg_stat_reset_single_table_counters('proef_omvang'::regclass)")

        assertEquals(250, rijenInProef())
    }

    private fun rijenInProef(): Long = meting.lees().tabellen!!.single { it.naam == "proef_omvang" }.rijen

    @Test
    fun `de pool meldt zijn maximum met hetzelfde label als de meters van Agroal`() {
        assertEquals(
            dataSource.configuration.connectionPoolConfiguration().maxSize().toDouble(),
            waarde("fbs.database.pool.maximum"),
        )
        assertEquals(
            registry.get("agroal.active.count").gauge().id.tags.toSet(),
            registry.get("fbs.database.pool.maximum").gauge().id.tags.toSet(),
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
        val duurVoor = achtergrondDuur()

        voerUit("SELECT pg_sleep(0.2)")

        assertEquals(verzoekVoor, bewerkingen("verzoek"))
        assertTrue(bewerkingen("achtergrond") > achtergrondVoor)
        assertTrue(achtergrondDuur() - duurVoor >= 200)
    }

    private fun achtergrondDuur(): Double =
        registry.get("fbs.database.bewerking").tag("herkomst", "achtergrond").timer().totalTime(MILLISECONDEN)

    private fun driverEigenschappen(): Properties =
        dataSource.configuration.connectionPoolConfiguration().connectionFactoryConfiguration().jdbcProperties()

    // Zo blijft een hangende meting ruim binnen haar interval.
    @Test
    fun `openen en meten samen duren hooguit een halve minuut`() {
        val openen = Duration.ofSeconds(driverEigenschappen().getProperty("loginTimeout").toLong())

        assertTrue(openen + DatabaseMeting.NETWERK_TIMEOUT <= Duration.ofSeconds(30))
    }

    // De melding over een stilstaande meting gaat na drie minuten af.
    @Test
    fun `de meting draait minstens elke minuut`() {
        assertTrue(interval <= Duration.ofMinutes(1), "interval=$interval")
    }

    private companion object {
        const val ANDERE_ROL = "proef_rol"

        const val POGINGEN = 10

        const val WACHT_MS = 300L

        // PostgreSQL telt anders pas na een seconde, en dan boven op de stand van ANALYZE.
        const val TELLING_NU = "SELECT pg_stat_force_next_flush()"

        const val CLIENTS = "SELECT count(*) FROM pg_stat_activity WHERE backend_type = 'client backend'"

        val MILLISECONDEN = java.util.concurrent.TimeUnit.MILLISECONDS
    }
}
