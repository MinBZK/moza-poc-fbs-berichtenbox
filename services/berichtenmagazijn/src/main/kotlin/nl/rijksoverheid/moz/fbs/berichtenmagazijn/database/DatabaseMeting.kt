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
import java.sql.Connection
import java.sql.ResultSet
import java.sql.SQLException
import java.time.Duration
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

    // Vanaf de start, zodat een pod waar de meting nooit draait na een paar minuten opvalt.
    private val laatsteMeting = AtomicLong(System.nanoTime())

    private val inGebruik = Grens.entries.associateWith { AtomicLong() }

    private val maximum = Grens.entries.associateWith { AtomicLong() }

    private val omvang = (TABELLEN + OVERIG).associateWith { AtomicLong() }

    private val rijen = GETELD.associateWith { AtomicLong() }

    fun registreer(@Observes start: StartupEvent) {
        gauge("fbs.database.bereikbaar", bereikbaar, "Of de laatste meting de database bereikte (1 = ja)")

        // Een leeftijd en geen tijdstip: dan doet een klok die afwijkt van die van Prometheus er niet toe.
        Gauge.builder("fbs.database.meting.leeftijd.seconds", laatsteMeting) {
            (System.nanoTime() - it.get()) / NANOS_PER_SECONDE
        }
            .description("Hoe lang geleden de laatste meting klaar was, geslaagd of niet")
            .register(registry)

        for (grens in Grens.entries) {
            // Zonder verse telling geen waarde: een oude stand wijst bij een volle database naar ruimte die er niet is.
            Gauge.builder("fbs.database.connections", inGebruik.getValue(grens)) {
                if (bereikbaar.get() == 1L) it.get().toDouble() else Double.NaN
            }
                .description("Open connections")
                .tag("grens", grens.label)
                .register(registry)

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

    /**
     * Mislukt de meting, dan is `bereikbaar` het signaal. Hangt ze, of draait ze niet, dan blijft die op
     * zijn oude stand en loopt `meting.leeftijd` op.
     */
    // Elke fout, ook een die geen SQLException is: de scheduler zou haar loggen en `bereikbaar` op 1 laten.
    @Suppress("TooGenericExceptionCaught")
    internal fun meet(lezer: () -> Stand) {
        try {
            zet(lezer())

            if (bereikbaar.getAndSet(1) == 0L) log.info("Database weer bereikbaar")
        } catch (ex: Exception) {
            val sqlState = (ex as? SQLException)?.sqlState

            // Alleen de eerste keer met de oorzaak, anders elke minuut dezelfde stack.
            if (bereikbaar.getAndSet(0) == 1L) {
                log.errorf(
                    Foutspoor.van(ex),
                    "Database niet bereikbaar of geen verbinding vrij (SQLState %s)",
                    sqlState,
                )
            } else {
                log.warnf("Database nog steeds niet bereikbaar (SQLState %s)", sqlState)
            }
        } finally {
            laatsteMeting.set(System.nanoTime())
        }
    }

    internal fun lees(grens: Duration = NETWERK_TIMEOUT): Stand = dataSource.connection.use { connection ->
        connection.begrensd(grens) { Stand(leesConnections(connection), leesTabellen(connection)) }
    }

    private fun leesConnections(connection: Connection): Map<Grens, Connections> =
        connection.createStatement().use { statement ->
            statement.queryTimeout = QUERY_TIMEOUT_SECONDEN

            statement.executeQuery(CONNECTIONS).use { rij ->
                rij.next()
                naarConnections(rij)
            }
        }

    /** `null` als de omvang niet te lezen is, bijvoorbeeld door een lock op een tabel; de database antwoordt dan wel. */
    private fun leesTabellen(connection: Connection): List<Tabel>? =
        try {
            connection.createStatement().use { statement ->
                statement.queryTimeout = QUERY_TIMEOUT_SECONDEN

                statement.executeQuery(TABELOMVANG).use { rij ->
                    generateSequence { if (rij.next()) Tabel(rij.getString(1), rij.getLong(2), rij.getLong(3)) else null }
                        .toList()
                }
            }
        } catch (ex: SQLException) {
            // Dan is niet de omvang het probleem, maar de database of het netwerk.
            if (connection.isClosed) throw ex

            log.warnf("Omvang van de database niet gemeten; vorige waarden blijven staan (SQLState %s)", ex.sqlState)
            null
        }

    private fun naarConnections(rij: ResultSet): Map<Grens, Connections> {
        val serverMaximum = rij.getLong(4)
        val rolMaximum = rij.getLong(3).takeIf { it != GEEN_LIMIET } ?: serverMaximum

        return mapOf(
            Grens.ROL to Connections(rij.getLong(1), minOf(rolMaximum, serverMaximum)),
            Grens.SERVER to Connections(rij.getLong(2), serverMaximum),
        )
    }

    private fun zet(stand: Stand) {
        for ((grens, waarde) in stand.connections) {
            inGebruik.getValue(grens).set(waarde.inGebruik)
            maximum.getValue(grens).set(waarde.maximum)
        }

        val tabellen = stand.tabellen ?: return
        val perLabel = tabellen.groupBy { if (it.naam in TABELLEN) it.naam else OVERIG }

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

    internal data class Stand(val connections: Map<Grens, Connections>, val tabellen: List<Tabel>?)

    internal companion object {
        /** Vaste labelwaarden; een andere tabel in het schema telt onder [OVERIG]. */
        val TABELLEN =
            setOf("berichten", "bijlagen", "bericht_status", "publicatie_deliveries", "logboek_dataverwerkingen")

        const val OVERIG = "overig"

        private val GETELD = setOf("berichten", "bijlagen")

        private const val NANOS_PER_SECONDE = 1e9

        private const val QUERY_TIMEOUT_SECONDEN = 5

        /** Ruimer dan beide queries samen, dus alleen voor een server die niet meer antwoordt. */
        internal val NETWERK_TIMEOUT = Duration.ofSeconds(15)

        /** `rolconnlimit` van een rol zonder eigen limiet. */
        private const val GEEN_LIMIET = -1L

        // Een gewone rol ziet van andermans sessies wel het bestaan en de gebruiker, niet de query.
        // Achtergrondprocessen van de server missen een database of een gebruiker en tellen zo niet mee;
        // `backend_type` is voor een gewone rol leeg bij andermans sessies.
        private val CONNECTIONS = """
            SELECT (SELECT count(*) FROM pg_stat_activity WHERE usename = current_user AND datid IS NOT NULL),
                   (SELECT count(*) FROM pg_stat_activity WHERE usesysid IS NOT NULL AND datid IS NOT NULL),
                   (SELECT rolconnlimit FROM pg_roles WHERE rolname = current_user),
                   current_setting('max_connections')::int
                     - current_setting('superuser_reserved_connections')::int
                     - coalesce(current_setting('reserved_connections', true), '0')::int
        """.trimIndent()

        // Per tabel en niet per database: magazijnen kunnen een database delen, elk met een eigen schema.
        // Het aantal rijen is een schatting; elke minuut echt tellen leest de hele tabel. De lopende telling
        // begint na een crash van PostgreSQL op 0, `reltuples` blijft dan op de stand van de laatste analyse.
        private val TABELOMVANG = """
            SELECT c.relname, pg_total_relation_size(c.oid), greatest(pg_stat_get_live_tuples(c.oid), c.reltuples::bigint, 0)
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = current_schema() AND c.relkind = 'r'
        """.trimIndent()
    }
}

/**
 * Voert [werk] uit met een grens op het wachten op de server. `queryTimeout` alleen volstaat niet: die vraagt
 * de server om te stoppen, en een server die niet antwoordt doet dat ook niet. De driver sluit de connection
 * als de grens bereikt is. Het openen van een connection valt hierbuiten; daarvoor geldt `loginTimeout`.
 */
internal fun <T> Connection.begrensd(grens: Duration, werk: () -> T): T {
    val vorige = networkTimeout
    setNetworkTimeout(Runnable::run, grens.toMillis().toInt())

    try {
        return werk()
    } finally {
        if (!isClosed) setNetworkTimeout(Runnable::run, vorige)
    }
}
