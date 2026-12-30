package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import com.fasterxml.jackson.core.JsonProcessingException
import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hoe het doorsturen van een handeling naar een magazijn verloopt: de duur en de soort fout, per magazijn.
 * Ophaalrondes tellen hier niet mee; die lopen via de sessiecache.
 *
 * Meet de aanroep zelf, binnen [mapUpstreamFout]: daarna is een timeout niet meer van een 500 te
 * onderscheiden. Start een meting pas nadat [MagazijnRouter] het magazijn herkende: het `magazijnId` komt van
 * de afnemer, en alleen een OIN uit het register mag een label worden.
 */
@ApplicationScoped
class DoorstuurMeting(
    private val registry: MeterRegistry,
    private val register: Magazijnregister,
) {

    enum class Uitkomst(val label: String) {
        GESLAAGD("geslaagd"),

        /** Een 4xx. Het magazijn werkt, maar kent het bericht niet of weigert de toegang. */
        GEWEIGERD("geweigerd"),
        TIMEOUT("timeout"),

        /** Er kwam een antwoord, maar geen bruikbaar: een 5xx, een redirect of een onleesbare of lege inhoud. */
        FOUTANTWOORD("foutantwoord"),

        /** Geen connection, of die viel weg tijdens het antwoord. */
        ONBEREIKBAAR("onbereikbaar"),
        INTERNE_FOUT("interne_fout"),
    }

    fun registreer(@Observes start: StartupEvent) {
        for (magazijnId in register.alle().map { it.oin.waarde }) {
            Uitkomst.entries.forEach { teller(magazijnId, it) }
            timer(magazijnId)
        }
    }

    /** Meet [aanroep] als geheel; [beoordeel] mag een antwoord dat wel aankwam alsnog afkeuren. */
    fun <T> meet(magazijnId: String, beoordeel: (T) -> Uitkomst = { Uitkomst.GESLAAGD }, aanroep: () -> T): T {
        val doorsturing = start(magazijnId)

        return doorsturing.tijdens { aanroep().also { doorsturing.klaar(beoordeel(it)) } }
    }

    /** Voor een antwoord dat in stukken binnenkomt. De aanroeper sluit af met [Doorsturing.klaar]. */
    fun start(magazijnId: String): Doorsturing = Doorsturing(magazijnId)

    /** Eén doorgestuurd verzoek; de duur en de uitkomst tellen elk hooguit één keer. */
    inner class Doorsturing internal constructor(private val magazijnId: String) {
        private val sinds = System.nanoTime()
        private val beantwoord = AtomicBoolean()
        private val klaar = AtomicBoolean()

        /** Laat een fout uit [aanroep] ongewijzigd door, en telt hem. */
        fun <T> tijdens(aanroep: () -> T): T =
            try {
                aanroep()
            } catch (e: Throwable) {
                klaar(e)

                throw e
            }

        /**
         * Legt de duur vast zonder al een uitkomst te kiezen. Voor een bijlage die daarna nog streamt: hoe lang
         * dat duurt, bepaalt de afnemer en niet het magazijn.
         */
        fun beantwoord() {
            if (beantwoord.compareAndSet(false, true)) timer(magazijnId).record(System.nanoTime() - sinds, TimeUnit.NANOSECONDS)
        }

        fun klaar(uitkomst: Uitkomst) {
            beantwoord()

            if (klaar.compareAndSet(false, true)) teller(magazijnId, uitkomst).increment()
        }

        fun klaar(fout: Throwable) = klaar(uitkomstVan(fout))
    }

    private fun teller(magazijnId: String, uitkomst: Uitkomst): Counter =
        Counter.builder("fbs.magazijn.doorsturen")
            .description("Naar een magazijn doorgestuurde handelingen, per uitkomst")
            .tag("magazijn", magazijnId)
            .tag("uitkomst", uitkomst.label)
            .register(registry)

    private fun timer(magazijnId: String): Timer =
        Timer.builder("fbs.magazijn.doorsturen.duur")
            .description("Hoe lang een magazijn over een doorgestuurde handeling deed")
            .tag("magazijn", magazijnId)
            .register(registry)

    internal companion object {
        /** Een keten van oorzaken kan in zichzelf teruglopen. */
        private const val MAX_OORZAKEN = 10

        fun uitkomstVan(status: Int): Uitkomst = when (status) {
            in 200..299 -> Uitkomst.GESLAAGD
            in 400..499 -> Uitkomst.GEWEIGERD
            else -> Uitkomst.FOUTANTWOORD
        }

        fun uitkomstVan(fout: Throwable): Uitkomst {
            val oorzaken = generateSequence(fout) { it.cause }.take(MAX_OORZAKEN).toList()
            val status = oorzaken.firstNotNullOfOrNull { (it as? WebApplicationException)?.response?.status }

            return when {
                oorzaken.any { it is TimeoutException || it is SocketTimeoutException } -> Uitkomst.TIMEOUT
                // Een onleesbaar antwoord komt van de REST-client als een 200 met de Jackson-fout als oorzaak.
                oorzaken.any { it is JsonProcessingException } -> Uitkomst.FOUTANTWOORD
                status != null -> if (status in 400..499) Uitkomst.GEWEIGERD else Uitkomst.FOUTANTWOORD
                // Zonder oorzaak: een antwoord met een ander mediatype dan afgesproken, of zonder.
                fout is ProcessingException && fout.cause == null -> Uitkomst.FOUTANTWOORD
                oorzaken.any { it is ProcessingException || it is IOException } -> Uitkomst.ONBEREIKBAAR
                else -> Uitkomst.INTERNE_FOUT
            }
        }
    }
}
