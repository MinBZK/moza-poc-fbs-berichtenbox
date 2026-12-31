package nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.vertx.http.runtime.CurrentVertxRequest
import io.quarkus.vertx.http.runtime.filters.Filters
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Telt elke aanmelding één keer, per afzender en uitkomst, elke weigering per reden, en elke geaccepteerde
 * aanmelding naar wat ermee gebeurde.
 *
 * Dat laatste staat bewust niet per afzender: [Verwerking] hangt af van de sessie van de ontvanger. Een
 * magazijn weet aan wie het wanneer aanmeldde, en zou bij weinig verkeer zien of die ontvanger ingelogd is.
 *
 * Geteld op de Vert.x-laag, vlak voor het antwoord de deur uit gaat: onleesbare JSON en een te grote
 * body bereiken [AanmeldService] niet, en een schrijffout van het logboek treedt pas op
 * nadat de service klaar is. De statuscode is daarom leidend; de service vult alleen aan wat daar niet uit blijkt.
 *
 * De afzender komt uit de body en is dus vrije invoer: alleen een OIN uit het magazijnregister wordt een
 * label, al het andere telt onder [ONBEKEND]. De reden staat op een eigen teller, zodat het aantal reeksen
 * per magazijn klein blijft. Alles staat vanaf de start op 0, anders ziet `increase()` het eerste geval niet.
 */
@ApplicationScoped
class AanmeldMeting(
    private val registry: MeterRegistry,
    private val register: Magazijnregister,
    private val verzoek: CurrentVertxRequest,
) {

    enum class Uitkomst(val label: String) {
        GEACCEPTEERD("geaccepteerd"),
        GEWEIGERD("geweigerd"),

        /** Een storing aan onze kant (5xx); het magazijn biedt de aanmelding opnieuw aan. */
        MISLUKT("mislukt"),

        /** De connection viel weg vóór het antwoord. De verwerking loopt door, dus het bericht kan bijgeschreven zijn. */
        AFGEBROKEN("afgebroken"),
    }

    /** Wat er met een geaccepteerde aanmelding gebeurde. */
    enum class Verwerking(val label: String) {
        BIJGESCHREVEN("bijgeschreven"),

        /** Er is niets gedaan: de ontvanger heeft geen opgehaalde lijst. Het normale geval. */
        GEEN_LIJST("geen_lijst"),
        DUBBEL("dubbel"),
    }

    enum class Weigering(val label: String) {
        ONLEESBAAR("onleesbaar"),
        TE_GROOT("te_groot"),
        ONGELDIGE_ENVELOP("ongeldige_envelop"),
        ONGELDIGE_GEGEVENS("ongeldige_gegevens"),

        /** De afzender staat niet in ons magazijnregister: eerder een fout in onze inschrijving dan in de aanmelding. */
        ONBEKENDE_AFZENDER("onbekende_afzender"),
    }

    fun registreer(@Observes filters: Filters) {
        val afzenders = register.alle().map { it.oin.waarde } + ONBEKEND

        afzenders.forEach { afzender -> Uitkomst.entries.forEach { teller(afzender, it) } }
        Verwerking.entries.forEach(::verwerkingTeller)
        Weigering.entries.forEach(::weigeringTeller)
        doorgezetTeller()

        filters.register(
            { context ->
                if (isAanmelding(context)) telAan(context)

                context.next()
            },
            PRIORITEIT,
        )
    }

    /** Legt vast van welke afzender het lopende verzoek zegt te zijn. */
    fun afzender(oin: String?) {
        val label = if (register.alle().any { it.oin.waarde == oin }) oin else ONBEKEND

        verzoek.current?.put(AFZENDER, label)
    }

    /** Legt vast wat er met het lopende verzoek gebeurde; de statuscode is in elk van die gevallen 202. */
    fun geaccepteerd(verwerking: Verwerking) {
        verzoek.current?.put(VERWERKING, verwerking)
    }

    /** Legt vast waarom het lopende verzoek geweigerd wordt. */
    fun geweigerd(reden: Weigering) {
        verzoek.current?.put(REDEN, reden)
    }

    /**
     * Eén aangemeld bericht dat naar één open berichtenbox gaat. Dat gebeurt op de pod waar die box
     * openstaat, niet op de pod van de aanmelding; twee open vensters tellen dus twee keer.
     */
    fun doorgezet() {
        doorgezetTeller().increment()
    }

    private fun telAan(context: RoutingContext) {
        val geteld = AtomicBoolean()

        context.addHeadersEndHandler {
            if (geteld.compareAndSet(false, true)) tel(context)
        }

        context.addEndHandler {
            if (geteld.compareAndSet(false, true)) teller(afzenderVan(context), Uitkomst.AFGEBROKEN).increment()
        }
    }

    private fun tel(context: RoutingContext) {
        val status = context.response().statusCode

        val uitkomst = when (status) {
            in GESLAAGD -> Uitkomst.GEACCEPTEERD
            in CLIENTFOUT -> Uitkomst.GEWEIGERD
            else -> Uitkomst.MISLUKT
        }

        teller(afzenderVan(context), uitkomst).increment()

        if (uitkomst == Uitkomst.GEWEIGERD) weigeringTeller(reden(context, status)).increment()

        if (uitkomst == Uitkomst.GEACCEPTEERD) context.get<Verwerking>(VERWERKING)?.let { verwerkingTeller(it).increment() }
    }

    private fun reden(context: RoutingContext, status: Int): Weigering =
        context.get<Weigering>(REDEN) ?: if (status == TE_GROOT) Weigering.TE_GROOT else Weigering.ONLEESBAAR

    private fun afzenderVan(context: RoutingContext): String = context.get<String>(AFZENDER) ?: ONBEKEND

    private fun isAanmelding(context: RoutingContext): Boolean =
        context.request().method() == HttpMethod.POST && PAD.matches(context.normalizedPath())

    private fun teller(afzender: String, uitkomst: Uitkomst): Counter =
        Counter.builder("fbs.aanmelding")
            .description("Aanmeldingen van nieuwe berichten, per afzender en uitkomst")
            .tag("afzender", afzender)
            .tag("uitkomst", uitkomst.label)
            .register(registry)

    private fun verwerkingTeller(verwerking: Verwerking): Counter =
        Counter.builder("fbs.aanmelding.geaccepteerd")
            .description("Geaccepteerde aanmeldingen, naar wat ermee gebeurde")
            .tag("verwerking", verwerking.label)
            .register(registry)

    private fun weigeringTeller(reden: Weigering): Counter =
        Counter.builder("fbs.aanmelding.geweigerd")
            .description("Geweigerde aanmeldingen per reden")
            .tag("reden", reden.label)
            .register(registry)

    private fun doorgezetTeller(): Counter =
        Counter.builder("fbs.aanmelding.doorgezet")
            .description("Aangemelde berichten die naar een open berichtenbox zijn doorgezet, per box")
            .register(registry)

    companion object {
        const val ONBEKEND = "onbekend"

        // JAX-RS negeert een matrixparameter (`;a=b`) bij het kiezen van de resource.
        private val PAD = Regex("/api/v1/aanmeldingen(;[^/]*)?/?")

        private const val AFZENDER = "fbs.aanmelding.afzender"

        private const val VERWERKING = "fbs.aanmelding.verwerking"

        private const val REDEN = "fbs.aanmelding.reden"

        /** Vóór de grens op de bodygrootte van Quarkus, die zelf antwoordt en niet doorgeeft. */
        private const val PRIORITEIT = 9_000

        private const val TE_GROOT = 413

        private val GESLAAGD = 200..299

        private val CLIENTFOUT = 400..499
    }
}
