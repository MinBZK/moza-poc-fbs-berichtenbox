package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import io.agroal.api.AgroalPoolInterceptor
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.quarkus.arc.Arc
import io.quarkus.vertx.http.runtime.CurrentVertxRequest
import jakarta.enterprise.context.ApplicationScoped
import java.sql.Connection
import java.util.Collections
import java.util.IdentityHashMap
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

    // Op de connection van de driver zelf: Agroal geeft bij elke aanroep een nieuwe wrapper mee. En op
    // identiteit, want een driver mag equals zelf invullen.
    private val gestart: MutableMap<Connection, Long> = Collections.synchronizedMap(IdentityHashMap())

    private val timers = Herkomst.entries.associateWith { herkomst ->
        Timer.builder("fbs.database.bewerking")
            .description("Hoe lang een databasebewerking een connection vasthield")
            .tag("herkomst", herkomst.label)
            .register(registry)
    }

    override fun onConnectionAcquire(connection: Connection) {
        gestart[connection.vanDriver()] = System.nanoTime()
    }

    override fun onConnectionReturn(connection: Connection) {
        val start = gestart.remove(connection.vanDriver()) ?: return

        timers.getValue(herkomst()).record(System.nanoTime() - start, TimeUnit.NANOSECONDS)
    }

    // Een connection die stukgaat, komt niet altijd terug in de pool.
    override fun onConnectionDestroy(connection: Connection) {
        gestart.remove(connection.vanDriver())
    }

    private fun Connection.vanDriver(): Connection = unwrap(Connection::class.java)

    private fun herkomst(): Herkomst {
        val inVerzoek = Arc.container()?.requestContext()?.isActive == true && verzoek.current != null

        return if (inVerzoek) Herkomst.VERZOEK else Herkomst.ACHTERGROND
    }

    private enum class Herkomst(val label: String) {
        VERZOEK("verzoek"),
        ACHTERGROND("achtergrond"),
    }
}
