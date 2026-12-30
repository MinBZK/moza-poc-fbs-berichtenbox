package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import io.agroal.api.AgroalDataSource
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier
import io.agroal.api.security.NamePrincipal
import io.agroal.api.security.SimplePassword
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.flywaydb.core.api.callback.Callback
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.Duration
import kotlin.io.path.writeText

@QuarkusTest
class NetworkTimeoutIntegrationTest {

    @Inject
    lateinit var dataSource: AgroalDataSource

    @Inject
    lateinit var meting: DatabaseMeting

    @Inject
    lateinit var flyway: Flyway

    @ConfigProperty(name = "quarkus.datasource.jdbc.url")
    lateinit var url: String

    @ConfigProperty(name = "quarkus.datasource.username")
    lateinit var gebruiker: String

    @ConfigProperty(name = "quarkus.datasource.password")
    lateinit var wachtwoord: String

    @ConfigProperty(name = "quarkus.transaction-manager.default-transaction-timeout")
    lateinit var transactieTimeout: Duration

    @ConfigProperty(name = "quarkus.datasource.jdbc.network-timeout")
    lateinit var netwerk: Duration

    @TempDir
    lateinit var map: Path

    @AfterEach
    fun ruimOp() {
        dataSource.connection.use { it.createStatement().use { s -> s.execute("DROP SCHEMA IF EXISTS $SCHEMA CASCADE") } }
    }

    // Eerst de transactie, die annuleert een trage query ook op de server; daarna pas de driver.
    @Test
    fun `elke connection wacht iets langer dan een transactie duurt`() {
        assertTrue(netwerk > transactieTimeout && netwerk <= transactieTimeout.multipliedBy(2), "netwerk=$netwerk")
        assertEquals(List(3) { netwerk.toMillis().toInt() }, timeouts(3))
    }

    // De limiet van de databaserol op ZAD is op dit getal berekend.
    @Test
    fun `de pool heeft twintig plaatsen`() {
        assertEquals(20, dataSource.configuration.connectionPoolConfiguration().maxSize())
    }

    // Zo opent het logboek zijn connection: buiten de pool, met alleen de URL uit de omgeving.
    @Test
    fun `een connection buiten de pool heeft ook een grens`() {
        DriverManager.getConnection(url, gebruiker, wachtwoord).use {
            assertEquals(15_000, it.networkTimeout)
        }
    }

    // Ruim onder de vijftien seconden: daarboven breekt `socketTimeout` de poging ook af.
    @Test
    fun `een server die zwijgt bij het openen houdt een connection buiten de pool niet vast`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { zwijger ->
            zwijger.soTimeout = 2_000
            // Zonder TLS, want op het antwoord daarop heeft de driver al een eigen timeout.
            val adres = "jdbc:postgresql://127.0.0.1:${zwijger.localPort}/x?sslmode=disable"
            val start = System.nanoTime()

            assertThrows(SQLException::class.java) { DriverManager.getConnection(adres, gebruiker, wachtwoord) }

            assertTrue(Duration.ofNanos(System.nanoTime() - start) < Duration.ofSeconds(13))

            // Ook de socket gaat dicht; zonder de eigen executor blijft hij achter.
            zwijger.accept().use { socket ->
                socket.soTimeout = 2_000
                socket.getInputStream().readAllBytes()
            }
        }
    }

    // De test verkort de timeout per connection; die van de pool afwachten duurt te lang.
    @Test
    fun `een query die blijft hangen kost geen plek in de pool en geen sessie op de server`() {
        val plaatsen = dataSource.configuration.connectionPoolConfiguration().maxSize()

        repeat(plaatsen + 2) { laatHangen(dataSource::getConnection) }

        assertEquals(0, dataSource.metrics.activeCount())
        wachtTotSessiesWegZijn()
    }

    // Het logboek opent na elke afgebroken insert een nieuwe connection.
    @Test
    fun `een hangende query buiten de pool kost geen sessie op de server`() {
        repeat(3) { laatHangen { DriverManager.getConnection(url, gebruiker, wachtwoord) } }

        wachtTotSessiesWegZijn()
    }

    // De meting zet een eigen timeout. Blijft die van de pool daarna weg, dan verdwijnt hij connection voor connection.
    @Test
    fun `de databasemeting laat de timeout van de pool staan`() {
        repeat(3) { meting.lees() }

        assertEquals(List(3) { netwerk.toMillis().toInt() }, timeouts(3))
    }

    @Test
    fun `een migratie mag langer duren dan de timeout`() {
        assertThrows(FlywayException::class.java) { migreer() }

        assertEquals(1, migreer(MigratieZonderTimeout()))
    }

    @Test
    fun `de migraties van de dienst hebben geen timeout`() {
        assertTrue(flyway.configuration.callbacks.any { it is MigratieZonderTimeout })
    }

    private fun laatHangen(open: () -> Connection) {
        val fout = assertThrows(SQLException::class.java) {
            open().use { connection ->
                connection.begrensd(Duration.ofMillis(50)) {
                    connection.createStatement().use { it.execute(HANGT) }
                }
            }
        }

        assertEquals(SocketTimeoutException::class.java, fout.cause?.javaClass)
    }

    private fun wachtTotSessiesWegZijn() {
        val einde = System.nanoTime() + Duration.ofSeconds(15).toNanos()

        while (hangendeSessies() > 0 && System.nanoTime() < einde) Thread.sleep(250)

        assertEquals(0, hangendeSessies(), "PostgreSQL hoort te stoppen als de client weg is")
    }

    private fun hangendeSessies(): Int = dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT count(*) FROM pg_stat_activity WHERE query = '$HANGT'").use { rij ->
                rij.next()
                rij.getInt(1)
            }
        }
    }

    private fun timeouts(aantal: Int): List<Int> {
        val connections = mutableListOf<Connection>()

        try {
            repeat(aantal) { connections += dataSource.connection }
            return connections.map { it.networkTimeout }
        } finally {
            connections.forEach(Connection::close)
        }
    }

    /** Eén migratie van een seconde, over een pool met een timeout van 300 ms. Geeft het aantal uitgevoerde migraties. */
    private fun migreer(vararg callbacks: Callback): Int {
        map.resolve("V1__traag.sql").writeText("SELECT pg_sleep(1);")

        val configuratie = AgroalDataSourceConfigurationSupplier().connectionPoolConfiguration { pool ->
            pool.maxSize(3).connectionFactoryConfiguration { factory ->
                factory.jdbcUrl(url)
                    .principal(NamePrincipal(gebruiker))
                    .credential(SimplePassword(wachtwoord))
                    .networkTimeout(Duration.ofMillis(300))
            }
        }

        return AgroalDataSource.from(configuratie).use { kort ->
            Flyway.configure()
                .dataSource(kort)
                .schemas(SCHEMA)
                .locations("filesystem:$map")
                .callbacks(*callbacks)
                .load()
                .migrate()
                .migrationsExecuted
        }
    }

    private companion object {
        const val SCHEMA = "proef_migratie"
        const val HANGT = "SELECT pg_sleep(60)"
    }
}
