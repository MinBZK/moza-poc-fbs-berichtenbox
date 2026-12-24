package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afhankelijkheid
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import kotlin.math.ceil

/**
 * Maakt van de getelde aanroepen de stand per dienst, met dezelfde regel als de dashboards en de meldingen in
 * `beheer/`: één geslaagde aanroep is bereikbaar, en anders wijst de kant met de meeste mislukkingen aan waar
 * het ligt, bij een gelijke stand onze eigen koppeling.
 */
internal class Bereikbaarheid(private val bron: Bronlezer) {

    fun van(reeksen: List<Prometheusreeks?>): List<Afhankelijkheid> =
        reeksen.map(::telling).groupBy(Telling::dienst).toSortedMap().map { (dienst, tellingen) -> stand(dienst, tellingen) }

    private fun telling(gelezen: Prometheusreeks?): Telling {
        val reeks = bron.verplicht(gelezen)
        val labels = bron.verplicht(reeks.metric)
        val aantal = reeks.value?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }

        return Telling(
            bron.verplicht(labels["afhankelijkheid"]),
            bron.verplicht(Kant.entries.firstOrNull { it.label == labels["kant"] }),
            bron.verplicht(labels["oorzaak"]),
            bron.verplicht(aantal),
        )
    }

    private fun stand(dienst: String, tellingen: List<Telling>): Afhankelijkheid {
        fun aantal(kant: Kant) = tellingen.filter { it.kant == kant }.sumOf(Telling::aantal)

        val gelukt = aantal(Kant.GEEN)
        val mislukt = aantal(Kant.DIENST) + aantal(Kant.KOPPELING)

        if (gelukt > 0) return Afhankelijkheid(dienst, Afhankelijkheid.StandEnum.BEREIKBAAR).percentageMislukt(percentage(mislukt, gelukt))

        if (mislukt <= 0) return Afhankelijkheid(dienst, Afhankelijkheid.StandEnum.GEEN_AANROEPEN)

        val kant = if (aantal(Kant.KOPPELING) >= aantal(Kant.DIENST)) Kant.KOPPELING else Kant.DIENST
        val stand = if (kant == Kant.KOPPELING) Afhankelijkheid.StandEnum.FOUT_IN_KOPPELING else Afhankelijkheid.StandEnum.STORING_BIJ_DIENST

        return Afhankelijkheid(dienst, stand).percentageMislukt(ALLES)
            .oorzaak(tellingen.filter { it.kant == kant }.maxBy(Telling::aantal).oorzaak)
    }

    // Naar boven, zodat een enkele mislukking niet als 0 leest; onder de 100 zolang er iets lukte.
    private fun percentage(mislukt: Double, gelukt: Double): Int =
        ceil(ALLES * mislukt / (mislukt + gelukt)).toInt().coerceAtMost(ALLES - 1)

    private data class Telling(val dienst: String, val kant: Kant, val oorzaak: String, val aantal: Double)

    /** De waarden van het label `kant`. */
    private enum class Kant(val label: String) {
        GEEN("geen"),
        DIENST("dienst"),
        KOPPELING("koppeling"),
    }

    private companion object {
        const val ALLES = 100
    }
}
