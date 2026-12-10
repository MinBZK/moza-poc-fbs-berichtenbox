package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * De meldingen die Alertmanager stuurde, in het geheugen. Geen database: na een herstart stuurt
 * Alertmanager de lopende meldingen bij de volgende `repeat_interval` opnieuw, en een gemiste
 * opgeloste melding is geen verlies. Tot die herhaling is de lijst onvolledig; [volledigVanaf] zegt
 * vanaf wanneer niet meer, zodat het scherm in die tijd geen "niets aan de hand" toont. Eén replica:
 * met twee pods kreeg elke pod een deel van de meldingen.
 *
 * Een opgeloste melding blijft [BEWAREN_NA_HERSTEL] staan, zodat zichtbaar is wat er speelde;
 * daarboven begrenst [MAXIMUM] het aantal, gelijk aan het maximum per bericht in de spec. De omvang
 * per melding begrenst het register zelf, ruimer dan een echte melding nodig heeft: de webhook
 * accepteert meer, want een te strenge spec weigert het hele bericht en dan valt een echte melding weg.
 */
@ApplicationScoped
class Meldingenregister(
    private val klok: Clock,
    @param:ConfigProperty(name = "beheerconsole.meldingen.herhaalinterval") private val herhaalinterval: Duration,
) {

    /** Vanaf dit moment heeft Alertmanager elke lopende melding minstens één keer opnieuw gestuurd. */
    val volledigVanaf: Instant = klok.instant().plus(herhaalinterval)

    /**
     * Wanneer de regel [HARTSLAG] het laatst binnenkwam. Die gaat altijd af: blijft hij uit, dan
     * staan Prometheus of Alertmanager stil, en dan komt er van geen enkele andere regel een melding.
     */
    val laatsteHartslag: Instant?
        get() = hartslag

    @Volatile
    private var hartslag: Instant? = null

    /** Eén melding zoals Alertmanager haar stuurt, los van het gegenereerde API-model. */
    data class Binnenkomend(
        val fingerprint: String,
        val actief: Boolean,
        val labels: Map<String, String>,
        val annotaties: Map<String, String>,
        val begonnenOp: Instant,
        val geeindigdOp: Instant?,
    )

    data class Melding(
        val id: String,
        val naam: String,
        val actief: Boolean,
        val ernst: String?,
        val samenvatting: String?,
        val beschrijving: String?,
        val handleiding: String?,
        val labels: Map<String, String>,
        val begonnenOp: Instant,
        val opgelostOp: Instant?,
        val laatstOntvangenOp: Instant,
    )

    private val meldingen = LinkedHashMap<String, Melding>()

    @Synchronized
    fun ontvang(binnenkomend: List<Binnenkomend>) {
        val nu = klok.instant()

        binnenkomend.forEach {
            if (it.labels[NAAM] == HARTSLAG) {
                if (it.actief) hartslag = nu
            } else {
                meldingen[it.fingerprint] = melding(it, nu)
            }
        }
        ruimOp(nu)
    }

    /** Eerst de lopende meldingen, dan de opgeloste; binnen elke groep de nieuwste eerst. */
    @Synchronized
    fun lijst(): List<Melding> {
        ruimOp(klok.instant())

        return meldingen.values.sortedWith(compareByDescending<Melding> { it.actief }.thenByDescending { it.begonnenOp })
    }

    private fun melding(m: Binnenkomend, nu: Instant) = Melding(
        id = m.fingerprint,
        naam = m.labels[NAAM] ?: "onbekend",
        actief = m.actief,
        ernst = m.labels[ERNST],
        samenvatting = m.annotaties["summary"]?.take(MAX_SAMENVATTING),
        beschrijving = m.annotaties["description"]?.take(MAX_BESCHRIJVING),
        handleiding = m.annotaties["runbook_url"]?.takeIf { isHttps(it) && it.length <= MAX_HANDLEIDING },
        labels = (m.labels - NAAM - ERNST).entries.take(MAX_LABELS).associate { it.key to it.value.take(MAX_LABELWAARDE) },
        begonnenOp = m.begonnenOp,
        opgelostOp = if (m.actief) null else eindtijd(m) ?: nu,
        laatstOntvangenOp = nu,
    )

    /**
     * Een eindtijd die niet na het begin ligt, is er geen: Alertmanager stuurt bij een lopende melding
     * `0001-01-01T00:00:00Z`. Wie daarvan alleen de status op `resolved` zet, kreeg anders een melding
     * die bij [ruimOp] meteen ouder was dan [BEWAREN_NA_HERSTEL].
     */
    private fun eindtijd(m: Binnenkomend) = m.geeindigdOp?.takeIf { it.isAfter(m.begonnenOp) }

    private fun ruimOp(nu: Instant) {
        meldingen.values.removeIf { it.opgelostOp != null && it.opgelostOp.isBefore(nu.minus(BEWAREN_NA_HERSTEL)) }

        if (meldingen.size <= MAXIMUM) return

        // Eerst de opgeloste weg, dan de lopende die het langst geen bericht kregen.
        val weg = meldingen.values
            .sortedWith(compareBy<Melding> { it.actief }.thenBy { it.laatstOntvangenOp })
            .take(meldingen.size - MAXIMUM)

        weg.forEach { meldingen.remove(it.id) }

        val lopend = weg.count { it.actief }

        // Dan klopt de teller op het scherm niet meer: dat hoort een beheerder te weten.
        if (lopend > 0) {
            log.warnf("%s: %d lopende melding(en) verdrongen; er lopen er meer dan %d", VERDRONGEN, lopend, MAXIMUM)
        }
    }

    companion object {
        val BEWAREN_NA_HERSTEL: Duration = Duration.ofHours(24)
        const val MAXIMUM = 1000

        const val MAX_LABELS = 20
        const val MAX_LABELWAARDE = 256
        const val MAX_SAMENVATTING = 500
        const val MAX_BESCHRIJVING = 2000
        const val MAX_HANDLEIDING = 2000

        /** De regel die altijd afgaat (demo/environment/zad-beheer/hartslag.yml); geen melding, een teken van leven. */
        const val HARTSLAG = "Watchdog"

        /** Alert-token in de log als het register een lopende melding laat vallen. */
        const val VERDRONGEN = "MELDINGEN_VERDRONGEN"

        private val log = Logger.getLogger(Meldingenregister::class.java)

        private const val NAAM = "alertname"
        private const val ERNST = "severity"

        // De link komt als href in het scherm: alleen https, geen `javascript:` of een ander schema.
        private fun isHttps(adres: String) = adres.startsWith("https://")
    }
}
