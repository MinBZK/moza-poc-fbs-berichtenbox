package nl.rijksoverheid.moz.fbs.beheerconsole.wissen

import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.Meetgegevens

/**
 * Alle cijfers over het wissen in één vraag, zodat ze bij hetzelfde moment horen. Het label `meting` houdt ze uit
 * elkaar.
 *
 * De tijdstippen staan in het geheugen van een pod en beginnen na een herstart op 0; het maximum over een week
 * houdt de laatste ronde vast. Wat er wacht, telt een pod pas bij zijn eerste ronde; een pod zonder ronde meet 0 en
 * telt dus niet mee. Daarna telt de laagste pod: een andere kan rijen tellen die deze net wist.
 */
internal object Wisvraag {

    fun voor(selectie: String): String = mapOf(
        Wisstand.GEMETEN to "count(${vers("fbs_retentie_wachtend", selectie)})",
        Wisstand.RONDE to "max(max_over_time(fbs_retentie_laatste_ronde_seconds$selectie[7d]))",
        Wisstand.GESLAAGD to "max(max_over_time(fbs_retentie_laatste_geslaagde_ronde_seconds$selectie[7d]))",
        Wisstand.WACHTEND to "min(${geteld("fbs_retentie_wachtend", selectie)})",
        Wisstand.ACHTERSTAND to "min(${geteld("fbs_retentie_achterstand_oudste_seconds", selectie)})",
        Wisstand.GEWIST to "sum(increase(fbs_retentie_verwijderd_total$selectie[7d]) or fbs_retentie_verwijderd_total$selectie * 0)",
        Wisstand.FOUTEN to "sum by (soort) (increase(fbs_retentie_fouten_total$selectie[1d]))",
        Wisstand.BESTOND to "max(max_over_time(process_uptime_seconds$selectie[1h] offset 36h))",
    ).map { (meting, vraag) -> "label_replace($vraag, \"${Wisstand.METING}\", \"$meting\", \"\", \"\")" }.joinToString(" or ")

    private fun vers(meetwaarde: String, selectie: String) = "last_over_time($meetwaarde$selectie[${Meetgegevens.VERS}])"

    private fun geteld(meetwaarde: String, selectie: String) =
        "${vers(meetwaarde, selectie)} and on (instance) ${vers("fbs_retentie_laatste_ronde_seconds", selectie)} > 0"
}
