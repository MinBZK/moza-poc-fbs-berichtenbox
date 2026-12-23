package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

/**
 * Waarom een aanmelding niet afgeleverd is, als labelwaarde in de meetwaarden. Een vaste lijst, zodat
 * elke reeks vanaf de start op 0 kan staan: `increase()` ziet de eerste fout van een reeks die pas bij
 * die fout ontstaat niet.
 *
 * De naam staat ook in `publicatie_deliveries.laatste_oorzaak` en in de beheerportaal-API: hernoemen of
 * verwijderen vraagt een migratie van bestaande rijen.
 */
enum class Mislukoorzaak(val label: String) {
    HTTP_FOUT("http_fout"),
    TIMEOUT("timeout"),
    NETWERKFOUT("netwerkfout"),
    TLS_FOUT("tls_fout"),
    CONFIGURATIEFOUT("configuratiefout"),
    SERIALISATIEFOUT("serialisatiefout"),
    OPBOUWFOUT("opbouwfout"),

    /** Het bericht is verwijderd tussen het plannen en het afleveren; er is geen poging gedaan. */
    BERICHT_ONTBREEKT("bericht_ontbreekt"),

    /** De opgeslagen aanmelding of het bericht zelf voldoet niet aan de eisen; er is geen poging gedaan. */
    ONLEESBAAR("onleesbaar"),
    ;

    companion object {
        // Geen else: een nieuw resultaat-subtype moet hier een eigen, begrensde waarde krijgen.
        fun van(resultaat: DownstreamResultaat.Mislukt): Mislukoorzaak = when (resultaat) {
            is DownstreamResultaat.HttpFout -> HTTP_FOUT
            is DownstreamResultaat.Timeout -> TIMEOUT
            is DownstreamResultaat.NetwerkFout -> NETWERKFOUT
            is DownstreamResultaat.TlsFout -> TLS_FOUT
            is DownstreamResultaat.ConfiguratieFout -> CONFIGURATIEFOUT
            is DownstreamResultaat.SerialisatieFout -> SERIALISATIEFOUT
            is DownstreamResultaat.OpbouwFout -> OPBOUWFOUT
        }
    }
}
