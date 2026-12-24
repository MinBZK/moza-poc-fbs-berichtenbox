package nl.rijksoverheid.moz.fbs.beheerconsole.wissen

import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.Prometheusreeks
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Wisfout
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Wisoverzicht
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Wisoverzicht.StandEnum
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Maakt van de meetwaarden van het definitief wissen één stand, met dezelfde grenzen als de meldingen
 * `MagazijnWissenStaatStil` en `MagazijnWisrondeBlijftUit` in `beheer/`. Een stilstand gaat voor een fout: dan is
 * er meer mis dan één ronde.
 */
internal class Wisstand(private val bron: Bronlezer, private val nu: Instant) {

    fun vul(overzicht: Wisoverzicht, gelezen: List<Prometheusreeks?>): Wisoverzicht {
        val reeksen = gelezen.map(bron::verplicht)
        val waarden = reeksen.groupBy { bron.verplicht(it.metric)[METING] }

        // Alleen deze eist een verse meting; zonder is het magazijn nu niet te meten, en zeggen de andere cijfers
        // alleen iets over vroeger.
        if (GEMETEN !in waarden) return overzicht.stand(StandEnum.GEEN_MEETGEGEVENS)

        fun waarde(meting: String): Double = bron.verplicht(waarden[meting]?.singleOrNull()?.getal())

        val ronde = tijdstip(waarde(RONDE))
        val geslaagd = tijdstip(waarde(GESLAAGD))
        val geteld = WACHTEND in waarden || ACHTERSTAND in waarden
        val wachtend = if (geteld) waarde(WACHTEND).roundToLong() else null
        val achterstand = if (geteld) waarde(ACHTERSTAND).roundToLong() else null
        val fouten = waarden[FOUTEN].orEmpty().mapNotNull(::fout).sortedBy(Wisfout::getSoort)

        return overzicht
            .stand(stand(ronde, achterstand ?: 0, BESTOND in waarden, fouten.isNotEmpty() || (ronde != null && ronde != geslaagd)))
            .laatsteRondeOp(ronde)
            .laatsteGeslaagdeRondeOp(geslaagd)
            .aantalWachtend(wachtend)
            .achterstandSeconden(achterstand)
            .aantalGewist(waarde(GEWIST).roundToLong())
            .fouten(fouten)
    }

    private fun stand(ronde: Instant?, achterstand: Long, bestond: Boolean, fouten: Boolean): StandEnum = when {
        achterstand > MAX_ACHTERSTAND.seconds -> StandEnum.STAAT_STIL
        ronde != null && Duration.between(ronde, nu) > MAX_ZONDER_RONDE -> StandEnum.STAAT_STIL
        ronde == null && bestond -> StandEnum.STAAT_STIL
        fouten -> StandEnum.FOUTEN
        ronde == null -> StandEnum.NOG_GEEN_RONDE
        else -> StandEnum.LOOPT
    }

    /** Het magazijn meet `0` zolang er sinds zijn start geen ronde was. */
    private fun tijdstip(seconden: Double): Instant? =
        seconden.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it.roundToLong()) }

    /** `increase` rekent door tot de randen van het venster, dus een fout telt zelden precies als 1. */
    private fun fout(reeks: Prometheusreeks): Wisfout? {
        val aantal = bron.verplicht(reeks.getal())
        val soort = bron.verplicht(reeks.metric?.get("soort"))

        return if (aantal > 0) Wisfout(soort, aantal.roundToInt().coerceAtLeast(1)) else null
    }

    companion object {
        /** Het label dat elke uitkomst in de ene vraag van [Wisvraag] herkenbaar maakt. */
        const val METING = "meting"

        const val GEMETEN = "gemeten"
        const val RONDE = "ronde"
        const val GESLAAGD = "geslaagd"
        const val WACHTEND = "wachtend"
        const val ACHTERSTAND = "achterstand"
        const val GEWIST = "gewist"
        const val FOUTEN = "fouten"
        const val BESTOND = "bestond"

        private val MAX_ACHTERSTAND = Duration.ofDays(2)
        private val MAX_ZONDER_RONDE = Duration.ofHours(36)
    }
}
