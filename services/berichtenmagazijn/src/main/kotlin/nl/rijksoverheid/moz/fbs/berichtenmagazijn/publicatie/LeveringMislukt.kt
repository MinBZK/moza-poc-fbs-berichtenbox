package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

/**
 * Fout-representatie voor het Logboek Dataverwerkingen van een levering die de afnemer zeker
 * niet bereikte: alleen de categorie, nooit de [DownstreamResultaat.Mislukt.reden].
 *
 * De wrapper zet de message als `exception.message` op een logregel die de betrokkene
 * draagt en bij een inzageverzoek naar buiten gaat. De reden bevat een exceptie-message met
 * host of adres van de afnemer, en bij een HTTP-fout een fragment van de response; die
 * horen daar niet. Het volledige foutbeeld staat, gesaneerd, in `laatste_fout` van de outbox-rij.
 *
 * Geen stacktrace: die wijst alleen naar deze factory, niet naar de fout zelf.
 */
class LeveringMislukt private constructor(beschrijving: String) :
    RuntimeException(beschrijving, null, false, false) {

    companion object {
        /**
         * `null` als de afnemer het bericht mogelijk wél kreeg. De toets zit hier en niet bij de
         * aanroeper: zo bewijst het bestaan van een [LeveringMislukt] dat er niets verstrekt is.
         */
        internal fun van(resultaat: DownstreamResultaat.Mislukt): LeveringMislukt? {
            if (!resultaat.zekerNietVerzonden) return null

            return LeveringMislukt(
                // Geen else: een nieuw Mislukt-subtype moet hier een bewuste keuze krijgen.
                when (resultaat) {
                    // Onbereikbaar zolang een HTTP-antwoord als onzeker telt; staat er voor de volledigheid.
                    is DownstreamResultaat.HttpFout -> "HttpFout ${resultaat.statusCode}"
                    is DownstreamResultaat.Timeout -> "Timeout"
                    is DownstreamResultaat.NetwerkFout -> "NetwerkFout"
                    is DownstreamResultaat.SerialisatieFout -> "SerialisatieFout"
                    // Het logboek legt vast dat er niets verstrekt is; een certificaatfout krijgt daar geen eigen categorie.
                    is DownstreamResultaat.ConfiguratieFout, is DownstreamResultaat.TlsFout -> "ConfiguratieFout"
                    is DownstreamResultaat.OpbouwFout -> "OpbouwFout"
                },
            )
        }
    }
}
