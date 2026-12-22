package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import io.agroal.api.AgroalPoolInterceptor
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.quarkus.arc.Arc
import io.quarkus.vertx.http.runtime.CurrentVertxRequest
import jakarta.enterprise.context.ApplicationScoped
import java.sql.Connection
import java.sql.SQLException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit

/**
 * De duur van databasebewerkingen: van het pakken van een connection uit de pool tot het teruggeven
 * na de commit. Zo telt elke query mee, ook native SQL en de commit zelf, zonder aanpassing per query.
 *
 * Verzoeken en achtergrondwerk apart: de publicatie houdt haar connection vast terwijl ze op de
 * bestemming wacht, en zou de duur van de verzoeken anders verstoppen.
 */
@ApplicationScoped
class ConnectionMeting(
    registry: MeterRegistry,
    private val verzoek: CurrentVertxRequest,
) : AgroalPoolInterceptor {

    // Op de connection van de driver zelf: Agroal geeft bij elke aanroep een nieuwe wrapper mee. Zwak,
    // want een verbroken connection is niet meer op te zoeken en mag hier niet blijven hangen.
    private val gestart: MutableMap<Connection, Long> = Collections.synchronizedMap(WeakHashMap())

    private val timers = Herkomst.entries.associateWith { herkomst ->
        Timer.builder("fbs.database.bewerking")
            .description("Hoe lang een databasebewerking een connection vasthield")
            .tag("herkomst", herkomst.label)
            .register(registry)
    }

    override fun onConnectionAcquire(connection: Connection) {
        connection.vanDriver()?.let { gestart[it] = System.nanoTime() }
    }

    override fun onConnectionReturn(connection: Connection) {
        val start = connection.vanDriver()?.let(gestart::remove) ?: return

        timers.getValue(herkomst()).record(System.nanoTime() - start, TimeUnit.NANOSECONDS)
    }

    // Een connection die stukgaat, komt niet altijd terug in de pool.
    override fun onConnectionDestroy(connection: Connection) {
        connection.vanDriver()?.let(gestart::remove)
    }

    // De driver weigert unwrap op een verbroken connection. Gooit een interceptor, dan ruimt Agroal die
    // connection niet op en is haar plek in de pool voorgoed bezet.
    private fun Connection.vanDriver(): Connection? =
        try {
            unwrap(Connection::class.java)
        } catch (_: SQLException) {
            null
        }

    private fun herkomst(): Herkomst {
        val inVerzoek = Arc.container()?.requestContext()?.isActive == true && verzoek.current != null

        return if (inVerzoek) Herkomst.VERZOEK else Herkomst.ACHTERGROND
    }

    private enum class Herkomst(val label: String) {
        VERZOEK("verzoek"),
        ACHTERGROND("achtergrond"),
    }
}
