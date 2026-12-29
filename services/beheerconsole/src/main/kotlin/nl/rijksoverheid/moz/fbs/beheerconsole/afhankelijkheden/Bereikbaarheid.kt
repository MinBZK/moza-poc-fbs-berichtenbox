package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Afhankelijkheid
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Kant
import kotlin.math.ceil

/**
 * Maakt van de getelde aanroepen de stand per dienst. Kwam de laatste mislukking na de laatste geslaagde aanroep,
 * of lukte er niets, dan is er een storing. Waar die ligt, zeggen de oorzaken die na de laatste geslaagde aanroep nog
 * voorkwamen: de kant met de meeste mislukkingen in het hele kwartier wint, bij een gelijke stand onze eigen koppeling.
 * Anders is de dienst bereikbaar.
 *
 * Dat is strenger dan de tegel op het dashboard en de meldingen in `beheer/`: die noemen een dienst pas een storing
 * als er een kwartier lang niets lukte. Een melding mag niet afgaan op één hapering; dit scherm bekijkt iemand juist
 * omdat er nu iets mis lijkt.
 */
internal class Bereikbaarheid(private val bron: Bronlezer) {

    /** [aantallen] zijn de aanroepen van het laatste kwartier, [laatsteKeer] wanneer er per reeks voor het laatst een bijkwam. */
    fun van(aantallen: List<Prometheusreeks?>, laatsteKeer: List<Prometheusreeks?>): List<Afhankelijkheid> {
        val tijden = laatsteKeer.map(::gemeten).associate { (soort, tijd) -> soort to tijd }

        return aantallen.map(::gemeten).map { (soort, aantal) -> Telling(soort, aantal, tijden[soort] ?: NOOIT) }
            .groupBy { it.soort.dienst }.toSortedMap().map { (dienst, tellingen) -> stand(dienst, tellingen) }
    }

    private fun gemeten(gelezen: Prometheusreeks?): Pair<Soort, Double> {
        val reeks = bron.verplicht(gelezen)
        val labels = bron.verplicht(reeks.metric)
        val soort = Soort(
            bron.verplicht(labels["afhankelijkheid"]),
            bron.verplicht(Kant.entries.firstOrNull { it.label == labels["kant"] }),
            bron.verplicht(labels["oorzaak"]),
        )

        return soort to bron.verplicht(reeks.getal())
    }

    private fun stand(dienst: String, tellingen: List<Telling>): Afhankelijkheid {
        val (gelukt, mislukt) = tellingen.filter { it.aantal > 0 }.partition { it.soort.kant == Kant.GEEN }

        if (mislukt.isEmpty() && gelukt.isEmpty()) return Afhankelijkheid(dienst, Afhankelijkheid.StandEnum.GEEN_AANROEPEN)

        val percentage = percentage(mislukt.sumOf(Telling::aantal), gelukt.sumOf(Telling::aantal))
        val laatstGelukt = gelukt.maxOfOrNull(Telling::laatst)
        // Een oorzaak die na de laatste geslaagde aanroep niet meer voorkwam, zegt niet waar de storing van nu ligt.
        val bepalend = if (laatstGelukt == null) mislukt else mislukt.filter { it.laatst > laatstGelukt }

        if (bepalend.isEmpty()) return Afhankelijkheid(dienst, Afhankelijkheid.StandEnum.BEREIKBAAR).percentageMislukt(percentage)

        val (koppeling, bijDienst) = bepalend.partition { it.soort.kant == Kant.KOPPELING }
        val inKoppeling = koppeling.sumOf(Telling::aantal) >= bijDienst.sumOf(Telling::aantal)
        val stand = if (inKoppeling) Afhankelijkheid.StandEnum.FOUT_IN_KOPPELING else Afhankelijkheid.StandEnum.STORING_BIJ_DIENST

        return Afhankelijkheid(dienst, stand).percentageMislukt(percentage)
            .oorzaak((if (inKoppeling) koppeling else bijDienst).maxBy(Telling::aantal).soort.oorzaak)
    }

    // Naar boven, zodat een enkele mislukking niet als 0 leest; onder de 100 zolang er iets lukte.
    private fun percentage(mislukt: Double, gelukt: Double): Int =
        if (gelukt <= 0) ALLES else ceil(ALLES * mislukt / (mislukt + gelukt)).toInt().coerceAtMost(ALLES - 1)

    private data class Soort(val dienst: String, val kant: Kant, val oorzaak: String)

    private data class Telling(val soort: Soort, val aantal: Double, val laatst: Double)

    private companion object {
        const val ALLES = 100
        const val NOOIT = 0.0
    }
}
