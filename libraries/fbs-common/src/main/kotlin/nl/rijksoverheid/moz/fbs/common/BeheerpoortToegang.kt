package nl.rijksoverheid.moz.fbs.common

import java.security.MessageDigest

/**
 * Wie de beheerpoort (`/q/metrics`) mag lezen: alleen wie een van de ingestelde bearer-tokens
 * meestuurt. Het eerste geeft het platform de dienst als `METRICS_AUTH_TOKEN`; op ZAD is dat de
 * dienst `metrics-scraper`, die hetzelfde token aan de Prometheus van het cluster geeft. Dat token
 * is geheim, ook voor het project zelf; een eigen Prometheus krijgt daarom een tweede token.
 *
 * De poort heeft geen route naar buiten, maar binnen het cluster is het pod-adres bereikbaar
 * voor alles wat het netwerkbeleid doorlaat. De meetwaarden bevatten geen persoonsgegevens,
 * wel de bedrijfsvoering: welke magazijnen er zijn, hoeveel berichten er wachten, waar het
 * logboek faalt. Dat hoort niet bij elke buur in het cluster.
 *
 * Framework-vrij en puur; het plaatsen op de router gebeurt per dienst
 * (`BeheerpoortBeveiliging`), want een HTTP-bedrading hier zou elke consumer van fbs-common
 * erven, ook die zonder HTTP-laag.
 */
object BeheerpoortToegang {

    /**
     * De profielen waarin de beheerpoort zonder token open mag staan, zodat een lokale
     * opstelling en de tests zonder geheim werken. Een exacte allowlist, net als bij de
     * transport-validators: een samengesteld profiel (`dev,demo`) valt erbuiten en blijft
     * dicht.
     */
    val PROFIELEN_ZONDER_TOKEN = setOf("dev", "test")

    /** Alert-token in de log als de poort buiten dev/test geen token heeft en dus alles weigert. */
    const val TOKEN_ONTBREEKT = "BEHEERPOORT_ZONDER_TOKEN"

    /** Alert-token in de log als een verzoek zonder geldig token kwam. */
    const val GEWEIGERD = "BEHEERPOORT_GEWEIGERD"

    private const val SCHEMA = "Bearer "

    /**
     * De geconfigureerde tokens zoals de poort ze gebruikt: zonder witruimte eromheen, en zonder
     * de tokens waar niets van overblijft. Een geheim dat met een newline is aangemaakt (`echo`
     * zonder `-n`) zou anders nooit gelijk zijn aan wat de scraper stuurt, en een token van alleen
     * spaties zou de poort sluiten zonder [TOKEN_ONTBREEKT] in de log.
     */
    fun ingesteld(tokens: Collection<String?>): List<String> =
        tokens.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.distinct()

    /** Is de poort dicht omdat er geen token is? Dan hoort [TOKEN_ONTBREEKT] in de log. */
    fun dichtZonderToken(tokens: Collection<String?>, profiel: String): Boolean =
        ingesteld(tokens).isEmpty() && profiel !in PROFIELEN_ZONDER_TOKEN

    /**
     * Mag dit verzoek door? [verwacht] zijn de geconfigureerde tokens, [authorization] de
     * `Authorization`-header zoals hij binnenkwam. Elk ingesteld token geeft toegang.
     *
     * Zonder geconfigureerd token is de poort alleen in [PROFIELEN_ZONDER_TOKEN] open. Elders
     * is hij dan dicht in plaats van open: een vergeten geheim mag geen open endpoint opleveren.
     * Mét token geldt de eis in elk profiel, ook in dev en test.
     */
    fun toegestaan(verwacht: Collection<String?>, authorization: String?, profiel: String): Boolean {
        val geheimen = ingesteld(verwacht)

        if (geheimen.isEmpty()) return profiel in PROFIELEN_ZONDER_TOKEN

        val aangeboden = bearer(authorization)?.toByteArray() ?: return false

        // Constante tijd per token, en elk token vergeleken: een vergelijking die bij het eerste
        // verschil of het eerste goede token stopt, verraadt via de looptijd hoeveel van een gok
        // klopt.
        return geheimen.fold(false) { goed, geheim -> MessageDigest.isEqual(aangeboden, geheim.toByteArray()) or goed }
    }

    /** Het token uit een `Authorization: Bearer <token>`-header; het schema is hoofdletterongevoelig (RFC 9110 11.1). */
    private fun bearer(authorization: String?): String? {
        if (authorization == null || authorization.length <= SCHEMA.length) return null

        if (!authorization.regionMatches(0, SCHEMA, 0, SCHEMA.length, ignoreCase = true)) return null

        return authorization.substring(SCHEMA.length)
    }
}
