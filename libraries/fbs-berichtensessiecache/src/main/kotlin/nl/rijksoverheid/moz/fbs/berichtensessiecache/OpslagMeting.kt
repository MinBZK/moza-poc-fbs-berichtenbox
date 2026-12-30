package nl.rijksoverheid.moz.fbs.berichtensessiecache

/**
 * De gezondheid van de tijdelijke opslag en hoeveel ontvangers er een sessie hebben. De waarden komen uit
 * [OpslagMeter]; een scrape leest de laatste en wacht dus nooit op Redis.
 *
 * Wat niet gemeten is, is `NaN` en geen 0: een alertregel op een drempel gaat daar niet op af, en een
 * grafiek toont een gat in plaats van een lege opslag.
 */
internal object OpslagMeting {

    /** [geheugen] is `null` als Redis de vraag ernaar weigerde of onbruikbaar beantwoordde. */
    data class Stand(val ontvangersMetSessie: Long, val geheugen: Geheugen?)

    /** [maximum] is `null` als Redis geen maximum kent (`maxmemory 0`). */
    data class Geheugen(val gebruikt: Long, val maximum: Long?)

    private sealed interface Meting {
        data object Geen : Meting
        data object Onbereikbaar : Meting
        data class Gelukt(val stand: Stand) : Meting
    }

    @Volatile
    private var laatste: Meting = Meting.Geen

    fun registreer() {
        laatste = Meting.Geen

        vervangGauge("fbs.opslag.bereikbaar", "1 = de tijdelijke opslag antwoordt, 0 = niet") {
            when (laatste) {
                Meting.Geen -> Double.NaN
                Meting.Onbereikbaar -> 0.0
                is Meting.Gelukt -> 1.0
            }
        }

        vervangGauge("fbs.opslag.geheugen", "Geheugen dat de tijdelijke opslag gebruikt", eenheid = BYTES) { uitStand { it.geheugen?.gebruikt } }
        vervangGauge("fbs.opslag.geheugen.maximum", "Het ingestelde maximum (maxmemory)", eenheid = BYTES) { uitStand { it.geheugen?.maximum } }

        vervangGauge("fbs.ontvangers.met.sessie", "Ontvangers met minstens een lopende sessie, over alle instanties samen") {
            uitStand { it.ontvangersMetSessie }
        }
    }

    fun gemeten(stand: Stand) {
        laatste = Meting.Gelukt(stand)
    }

    fun onbereikbaar() {
        laatste = Meting.Onbereikbaar
    }

    private fun uitStand(veld: (Stand) -> Long?): Double =
        (laatste as? Meting.Gelukt)?.let { veld(it.stand) }?.toDouble() ?: Double.NaN

    private const val BYTES = "bytes"
}
