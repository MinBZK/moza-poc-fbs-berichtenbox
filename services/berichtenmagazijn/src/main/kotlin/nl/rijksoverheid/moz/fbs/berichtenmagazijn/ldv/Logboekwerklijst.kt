package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerder
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.BeheerhandelingOpslag
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerhandelingen
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Handelingsoort

/** Wat een beheerder met de werklijst van het logboek doet: lezen, en een geval afhandelen. */
@ApplicationScoped
class Logboekwerklijst(private val opslag: LogboekafwijkingOpslag, private val handelingen: Beheerhandelingen) {

    fun lees(status: Afwijkingstatus, pagina: Int, paginagrootte: Int): Afwijkingenpagina = opslag.lees(status, pagina, paginagrootte)

    /**
     * Markeert het geval als afgehandeld, en legt vast wie dat deed. `false` als het dat al was, en `null` als het
     * geval niet bestaat; dan komt er ook niets in het spoor.
     */
    fun handelAf(beheerder: Beheerder, id: Long): Boolean? {
        val geval = opslag.vind(id) ?: return null
        val omschrijving = "geval $id: ${geval.afwijking.betreft}"

        return handelingen.voerUit(
            beheerder,
            Handelingsoort.LOGBOEKAFWIJKING_AFGEHANDELD,
            betreft = { nieuw -> if (nieuw) null else kort("was al afgehandeld, $omschrijving") },
            vooraf = kort(omschrijving),
        ) { opslag.handelAf(id) }
    }

    private fun kort(tekst: String) = tekst.take(BeheerhandelingOpslag.MAX_BETREFT)
}
