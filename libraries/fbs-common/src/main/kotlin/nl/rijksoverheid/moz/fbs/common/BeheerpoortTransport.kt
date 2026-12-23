package nl.rijksoverheid.moz.fbs.common

/**
 * De eis dat het token van de beheerportaal-API versleuteld over het netwerk gaat. Buiten `dev` en
 * `test` moet een dienst met zo'n token zeggen hoe: `app` (de beheerpoort heeft zelf TLS) of
 * `podnetwerk` (een bewuste keuze om op het netwerk tussen de pods te vertrouwen).
 *
 * Los van `fbs.http.tls.termination` van de applicatiepoort: die zegt dat de ingress TLS termineert,
 * niet dat het verkeer tussen pods versleuteld is.
 */
object BeheerpoortTransport {

    /** Alert-token in de log zolang de beheerportaal-API zonder eigen TLS draait. */
    const val ONVERSLEUTELD = "BEHEERPOORT_ONVERSLEUTELD"

    private const val APP = "app"

    private const val PODNETWERK = "podnetwerk"

    /**
     * Gooit als de instelling ontbreekt of niet klopt. Geeft `true` als de dienst mag starten maar
     * [ONVERSLEUTELD] in de log hoort.
     */
    fun valideer(instelling: String?, tlsIngesteld: Boolean, profiel: String): Boolean {
        if (profiel in BeheerpoortToegang.PROFIELEN_ZONDER_TOKEN) return false

        return when (instelling?.trim()) {
            APP -> {
                check(tlsIngesteld) {
                    "fbs.beheerpoort.tls=app, maar de beheerpoort heeft geen TLS: zet quarkus.management.ssl.certificate.* " +
                        "of quarkus.management.tls-configuration-name"
                }

                false
            }

            PODNETWERK -> true
            else -> error(
                "BEHEERPORTAAL_TOKEN is gezet, dus fbs.beheerpoort.tls (FBS_BEHEERPOORT_TLS) moet '$APP' of '$PODNETWERK' " +
                    "zijn: zonder TLS gaat het token leesbaar over het netwerk",
            )
        }
    }
}
