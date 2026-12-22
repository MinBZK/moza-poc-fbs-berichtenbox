package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import io.agroal.api.AgroalDataSource
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.runtime.StartupEvent
import io.quarkus.scheduler.Scheduled
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import java.sql.ResultSet
import java.sql.SQLException
import java.util.concurrent.atomic.AtomicLong

/**
 * De toestand van de database als meetwaarden: is hij bereikbaar, hoeveel connections zijn er in
 * gebruik, en hoe groot zijn de tabellen van dit magazijn.
 *
 * De pool van deze pod zegt niet genoeg: andere onderdelen kunnen dezelfde databaserol gebruiken en
 * hem samen vol maken, en een geweigerde connection telt niet mee in de tellers van de pool. Daarom
 * telt de database zelf, voor de rol en voor de server.
 *
 * Periodiek gemeten en niet per scrape. Elke pod leest dezelfde database, dus over pods hoort `max()`
 * of `min()`, geen `sum()`. De queries lezen alleen de systeemtabellen, geen berichten.
 */
@ApplicationScoped
class DatabaseMeting(
    private val registry: MeterRegistry,
    private val dataSource: AgroalDataSource,
) {

    private val log = Logger.getLogger(DatabaseMeting::class.java)

    // Flyway heeft de database al bereikt voordat deze bean bestaat.
    private val bereikbaar = AtomicLong(1)

    private val inGebruik = Grens.entries.associateWith { AtomicLong() }

    private val maximum = Grens.entries.associateWith { AtomicLong() }

    private val omvang = (TABELLEN + OVERIG).associateWith { AtomicLong() }

    private val rijen = GETELD.associateWith { AtomicLong() }

    fun registreer(@Observes start: StartupEvent) {
        gauge("fbs.database.bereikbaar", bereikbaar, "Of de laatste meting de database bereikte (1 = ja)")

        for (grens in Grens.entries) {
            gauge("fbs.database.connections", inGebruik.getValue(grens), "Open connections", "grens", grens.label)
            gauge(
                "fbs.database.connections.maximum",
                maximum.getValue(grens),
                "Connections die tegelijk open mogen staan",
                "grens",
                grens.label,
            )
        }

        for ((tabel, waarde) in omvang) {
            gauge("fbs.database.omvang.bytes", waarde, "Schijfruimte met indexen en grote velden", "tabel", tabel)
        }

        for ((tabel, waarde) in rijen) {
            gauge("fbs.database.rijen", waarde, "Aantal rijen, geschat door PostgreSQL", "tabel", tabel)
        }

        // Zelfde label als de poolmeters van Agroal, zodat een alertregel de twee op elkaar kan delen.
        Gauge.builder("fbs.database.pool.maximum", dataSource) {
            it.configuration.connectionPoolConfiguration().maxSize().toDouble()
        }
            .description("Connections die de pool van deze pod tegelijk mag openen")
            .tag("datasource", "default")
            .register(registry)
    }

    @Scheduled(every = "{magazijn.database.meting.interval}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    fun meet() = meet(::lees)

    /** Mislukt de meting, dan blijven de vorige waarden staan; `bereikbaar` is dan het signaal. */
    internal fun meet(lezer: () -> Stand) {
        try {
            zet(lezer())

            if (bereikbaar.getAndSet(1) == 0L) log.info("Database weer bereikbaar")
        } catch (ex: SQLException) {
            // Alleen de eerste keer met de oorzaak, anders elke minuut dezelfde stack.
            if (bereikbaar.getAndSet(0) == 1L) {
                log.errorf(
                    Foutspoor.van(ex),
                    "Database niet bereikbaar of geen verbinding vrij (SQLState %s)",
                    ex.sqlState,
                )
            } else {
                log.warnf("Database nog steeds niet bereikbaar (SQLState %s)", ex.sqlState)
            }
        }
    }

    internal fun lees(): Stand = dataSource.connection.use { connection ->
        connection.createStatement().use { statement ->
            statement.queryTimeout = QUERY_TIMEOUT_SECONDEN

            val connections = statement.executeQuery(CONNECTIONS).use { rij ->
                rij.next()
                leesConnections(rij)
            }

            val tabellen = statement.executeQuery(TABELOMVANG).use { rij ->
                generateSequence { if (rij.next()) Tabel(rij.getString(1), rij.getLong(2), rij.getLong(3)) else null }
                    .toList()
            }

            Stand(connections, tabellen)
        }
    }

    private fun leesConnections(rij: ResultSet): Map<Grens, Connections> {
        val serverMaximum = rij.getLong(4)
        val rolMaximum = rij.getLong(3).takeIf { it != GEEN_LIMIET } ?: serverMaximum

        return mapOf(
            Grens.ROL to Connections(rij.getLong(1), rolMaximum),
            Grens.SERVER to Connections(rij.getLong(2), serverMaximum),
        )
    }

    private fun zet(stand: Stand) {
        for ((grens, waarde) in stand.connections) {
            inGebruik.getValue(grens).set(waarde.inGebruik)
            maximum.getValue(grens).set(waarde.maximum)
        }

        val perLabel = stand.tabellen.groupBy { if (it.naam in TABELLEN) it.naam else OVERIG }

        omvang.forEach { (tabel, waarde) -> waarde.set(perLabel[tabel].orEmpty().sumOf { it.bytes }) }
        rijen.forEach { (tabel, waarde) -> waarde.set(perLabel[tabel].orEmpty().sumOf { it.rijen }) }
    }

    private fun gauge(naam: String, waarde: AtomicLong, uitleg: String, vararg labels: String) {
        Gauge.builder(naam, waarde) { it.get().toDouble() }.description(uitleg).tags(*labels).register(registry)
    }

    internal enum class Grens(val label: String) {
        /** De databaserol waarmee dit magazijn inlogt, met alles wat hem verder gebruikt. */
        ROL("rol"),

        /** De hele databaseserver, dus ook andere rollen. */
        SERVER("server"),
    }

    internal data class Connections(val inGebruik: Long, val maximum: Long)

    internal data class Tabel(val naam: String, val bytes: Long, val rijen: Long)

    internal data class Stand(val connections: Map<Grens, Connections>, val tabellen: List<Tabel>)

    internal companion object {
        /** Vaste labelwaarden; een andere tabel in het schema telt onder [OVERIG]. */
        val TABELLEN =
            setOf("berichten", "bijlagen", "bericht_status", "publicatie_deliveries", "logboek_dataverwerkingen")

        const val OVERIG = "overig"

        private val GETELD = setOf("berichten", "bijlagen")

        private const val QUERY_TIMEOUT_SECONDEN = 10

        /** `rolconnlimit` van een rol zonder eigen limiet. */
        private const val GEEN_LIMIET = -1L

        // Een gewone rol ziet van andermans sessies wel het bestaan en de gebruiker, niet de query.
        // Achtergrondprocessen van de server hebben geen gebruiker en tellen zo niet mee.
        private val CONNECTIONS = """
            SELECT (SELECT count(*) FROM pg_stat_activity WHERE usename = current_user),
                   (SELECT count(*) FROM pg_stat_activity WHERE usesysid IS NOT NULL),
                   (SELECT rolconnlimit FROM pg_roles WHERE rolname = current_user),
                   current_setting('max_connections')::int
                     - current_setting('superuser_reserved_connections')::int
                     - coalesce(current_setting('reserved_connections', true), '0')::int
        """.trimIndent()

        // Per tabel en niet per database: magazijnen kunnen een database delen, elk met een eigen schema.
        // Het aantal rijen is de schatting van PostgreSQL; elke minuut echt tellen leest de hele tabel.
        private val TABELOMVANG = """
            SELECT c.relname, pg_total_relation_size(c.oid), coalesce(pg_stat_get_live_tuples(c.oid), 0)
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = current_schema() AND c.relkind = 'r'
        """.trimIndent()
    }
}
