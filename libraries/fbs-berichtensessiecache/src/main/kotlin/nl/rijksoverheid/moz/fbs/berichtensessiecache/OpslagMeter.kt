package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.quarkus.redis.datasource.ReactiveRedisDataSource
import io.quarkus.runtime.StartupEvent
import io.smallrye.mutiny.Multi
import io.smallrye.mutiny.Uni
import io.smallrye.mutiny.subscription.Cancellable
import jakarta.annotation.PreDestroy
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.SessieRegister
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.time.Duration

/**
 * Vraagt de tijdelijke opslag periodiek hoe vol hij is en hoeveel ontvangers een sessie hebben, en legt dat
 * vast in [OpslagMeting]. Los van de scrape, zodat een trage Redis de meetgegevens niet ophoudt.
 *
 * Elke instantie meet zelf: zo is ook te zien dat één instantie de opslag niet bereikt. Een mislukte meting
 * stopt de volgende niet. In de log staat alleen de overgang, niet elke meting.
 */
@ApplicationScoped
internal class OpslagMeter(
    private val redis: ReactiveRedisDataSource,
    private val sessies: SessieRegister,
    @param:ConfigProperty(name = "berichtensessiecache.opslag-meting-interval", defaultValue = "PT15S")
    private val interval: Duration,
) {
    private val log = Logger.getLogger(OpslagMeter::class.java)

    // Nooit langer dan het interval: een hangende Redis hoort binnen één tussenpoos als onbereikbaar te tellen.
    private val timeout: Duration = minOf(interval, MAX_TIMEOUT)

    private var metingen: Cancellable? = null

    // Volatile, want elke meting kan op een andere thread lopen. Een lock is niet nodig: ze lopen na elkaar.
    @Volatile
    private var bereikbaar = true

    @Volatile
    private var zonderMaximumGemeld = false

    init {
        require(interval.isPositive) {
            "berichtensessiecache.opslag-meting-interval ($interval) moet groter zijn dan 0"
        }
    }

    fun start(@Observes start: StartupEvent) {
        BerichtenboxMeting.registreer()
        OpslagMeting.registreer()

        metingen = Multi.createFrom().ticks().every(interval)
            .onOverflow().drop()
            .onItem().transformToUniAndConcatenate { _ -> meet() }
            .subscribe().with({ }, { fout -> log.errorf("Meting van de tijdelijke opslag gestopt (fout=%s)", fout.javaClass.name) })
    }

    @PreDestroy
    fun stop() {
        metingen?.cancel()
    }

    /**
     * Eén meting; faalt nooit. Alleen de sessietelling bepaalt of de opslag bereikbaar is: die gebruikt
     * dezelfde rechten als de rest van de dienst, terwijl een beheerde Redis `INFO` kan weigeren.
     */
    fun meet(): Uni<Void> =
        Uni.createFrom().deferred { sessies.aantalOntvangersMetSessie() }
            .chain { ontvangers -> geheugen().map { OpslagMeting.Stand(ontvangers, it) } }
            .ifNoItem().after(timeout).fail()
            .onItem().invoke(::gelukt)
            .onFailure().invoke(::mislukt)
            .onFailure().recoverWithNull()
            .replaceWithVoid()

    private fun geheugen(): Uni<OpslagMeting.Geheugen?> =
        redis.execute("INFO", "memory")
            .map { leesGeheugen(it.toString()) }
            .onFailure().recoverWithNull()

    private fun gelukt(stand: OpslagMeting.Stand) {
        OpslagMeting.gemeten(stand)

        if (!bereikbaar) {
            bereikbaar = true
            log.info("Tijdelijke opslag weer bereikbaar")
        }

        if (stand.geheugen?.maximum == null && !zonderMaximumGemeld) {
            zonderMaximumGemeld = true
            log.warnf(
                "Tijdelijke opslag %s; er volgt dus geen melding als hij bijna vol is",
                if (stand.geheugen == null) "geeft zijn geheugen niet prijs (INFO)" else "heeft geen geheugenmaximum (maxmemory 0)",
            )
        }
    }

    // Alleen de soort: de melding van een Redis-fout kan een fragment van de invoer bevatten.
    private fun mislukt(fout: Throwable) {
        OpslagMeting.onbereikbaar()

        if (bereikbaar) {
            bereikbaar = false
            log.warnf("Tijdelijke opslag niet bereikbaar (fout=%s)", fout.javaClass.name)
        }
    }

    private fun leesGeheugen(info: String): OpslagMeting.Geheugen? {
        val velden = info.lines().filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':').trim() }
        val gebruikt = velden["used_memory"]?.toLongOrNull() ?: return null

        return OpslagMeting.Geheugen(gebruikt, velden["maxmemory"]?.toLongOrNull()?.takeIf { it > 0 })
    }

    private companion object {
        /** Gelijk aan de standaardtimeout van de facade: daarna krijgt ook de ondernemer een storing. */
        val MAX_TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}
