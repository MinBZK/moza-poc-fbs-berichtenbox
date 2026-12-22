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
import java.nio.file.Path
import java.sql.Connection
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
    lateinit var transactie: Duration

    @TempDir
    lateinit var map: Path

    @AfterEach
    fun ruimOp() {
        dataSource.connection.use { it.createStatement().use { s -> s.execute("DROP SCHEMA IF EXISTS $SCHEMA CASCADE") } }
    }

    // Korter breekt werk af dat nog kon slagen; langer helpt niet, want dan is de transactie al verlopen.
    @Test
    fun `elke connection heeft de timeout van een transactie`() {
        assertEquals(List(3) { transactie.toMillis().toInt() }, timeouts(3))
    }

    // De meting zet een eigen timeout. Blijft die van de pool daarna weg, dan verdwijnt hij connection voor connection.
    @Test
    fun `de databasemeting laat de timeout van de pool staan`() {
        repeat(3) { meting.lees() }

        assertEquals(List(3) { transactie.toMillis().toInt() }, timeouts(3))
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
            pool.maxSize(3).connectionFactoryConfiguration { fabriek ->
                fabriek.jdbcUrl(url)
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
    }
}
