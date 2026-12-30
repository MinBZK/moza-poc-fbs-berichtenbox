package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Metrics
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnClientFactory

/**
 * Hoeveel bruikbare berichten de magazijnen in ophaalrondes leverden; ongeldige en afgekapte tellen niet
 * mee. Een ronde haalt de lijst opnieuw op, dus een bericht telt in elke ronde weer mee: dit meet de stroom,
 * niet het aantal verschillende berichten.
 *
 * Het label `magazijn` is de OIN uit het register, en niet de afzender die een bericht zelf noemt: dat is
 * invoer van buiten. Op de globale registry, want deze library draait ook zonder registry-bean.
 */
internal object OpgehaaldeBerichtenMeting {

    /** Zet elke reeks op 0, zodat ook de eerste berichten van een magazijn als stijging zichtbaar zijn. */
    fun registreer(magazijnIds: Set<String>) = magazijnIds.forEach { teller(it) }

    fun opgehaald(magazijnId: String, aantal: Int) = teller(magazijnId).increment(aantal.toDouble())

    private fun teller(magazijnId: String): Counter =
        Counter.builder("fbs.berichten.opgehaald")
            .description("Berichten die een magazijn in ophaalrondes leverde")
            .tag("magazijn", magazijnId)
            .register(Metrics.globalRegistry)
}

@ApplicationScoped
internal class OpgehaaldeBerichtenMetingStart(private val clientFactory: MagazijnClientFactory) {

    fun registreer(@Observes start: StartupEvent) =
        OpgehaaldeBerichtenMeting.registreer(clientFactory.getAllMagazijnen().keys)
}
