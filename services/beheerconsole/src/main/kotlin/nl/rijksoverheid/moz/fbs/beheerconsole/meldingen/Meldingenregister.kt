package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import jakarta.enterprise.context.ApplicationScoped
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * De meldingen die Alertmanager stuurde, in het geheugen. Geen database: na een herstart stuurt
 * Alertmanager de lopende meldingen bij de volgende `repeat_interval` opnieuw, en een gemiste
 * opgeloste melding is geen verlies. Een opgeloste melding blijft [BEWAREN_NA_HERSTEL] staan, zodat
 * zichtbaar is wat er speelde; daarboven begrenst [MAXIMUM] het geheugen, ook bij een bericht vol
 * verschillende labels.
 */
@ApplicationScoped
class Meldingenregister(private val klok: Clock) {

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

        binnenkomend.forEach { meldingen[it.fingerprint] = melding(it, nu) }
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
        samenvatting = m.annotaties["summary"],
        beschrijving = m.annotaties["description"],
        handleiding = m.annotaties["runbook_url"]?.takeIf(::isHttps),
        labels = m.labels - NAAM - ERNST,
        begonnenOp = m.begonnenOp,
        opgelostOp = if (m.actief) null else m.geeindigdOp ?: nu,
        laatstOntvangenOp = nu,
    )

    private fun ruimOp(nu: Instant) {
        meldingen.values.removeIf { it.opgelostOp != null && it.opgelostOp.isBefore(nu.minus(BEWAREN_NA_HERSTEL)) }

        if (meldingen.size <= MAXIMUM) return

        // Eerst de opgeloste weg, dan de lopende die het langst geen bericht kregen.
        meldingen.values
            .sortedWith(compareBy<Melding> { it.actief }.thenBy { it.laatstOntvangenOp })
            .take(meldingen.size - MAXIMUM)
            .forEach { meldingen.remove(it.id) }
    }

    companion object {
        val BEWAREN_NA_HERSTEL: Duration = Duration.ofHours(24)
        const val MAXIMUM = 500

        private const val NAAM = "alertname"
        private const val ERNST = "severity"

        // De link komt als href in het scherm: alleen https, geen `javascript:` of een ander schema.
        private fun isHttps(adres: String) = adres.startsWith("https://")
    }
}
