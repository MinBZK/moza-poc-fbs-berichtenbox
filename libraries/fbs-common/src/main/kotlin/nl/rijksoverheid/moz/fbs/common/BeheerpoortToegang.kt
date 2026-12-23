package nl.rijksoverheid.moz.fbs.common

import java.security.MessageDigest

/**
 * Wie wat op de beheerpoort mag: alleen wie een bearer-token meestuurt dat voor dat [Onderdeel]
 * geldt. Een token voor de meetgegevens opent de beheerportaal-API niet, en andersom.
 *
 * Voor de meetgegevens (`/q/metrics`) zijn er twee tokens. Het eerste levert het platform, als
 * `METRICS_AUTH_TOKEN`; op ZAD doet dat de dienst `metrics-scraper`, die hetzelfde token aan de
 * Prometheus van het cluster geeft. Dat token is geheim, ook voor het project zelf; een eigen
 * Prometheus krijgt daarom een tweede token.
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

    /** Een deel van de beheerpoort met eigen tokens. */
    enum class Onderdeel(private val pad: String) {
        MEETGEGEVENS("/metrics"),
        BEHEERPORTAAL("/beheerportaal"),
        ;

        internal fun omvat(padOnderRoot: String): Boolean = padOnderRoot == pad || padOnderRoot.startsWith("$pad/")
    }

    /**
     * Bij welk onderdeel [genormaliseerdPad] hoort, of `null` als bij geen: dan geldt er geen enkel
     * token. Verwacht het genormaliseerde pad (`RoutingContext.normalizedPath()`), want daarop kiest
     * Vert.x de route: op het ruwe pad zou `/q/metrics/../beheerportaal/v1/x` als meetgegevens tellen.
     */
    fun onderdeel(genormaliseerdPad: String, root: String): Onderdeel? {
        val voorvoegsel = root.trim('/').let { if (it.isEmpty()) "" else "/$it" }

        if (!genormaliseerdPad.startsWith("$voorvoegsel/")) return null

        val padOnderRoot = genormaliseerdPad.removePrefix(voorvoegsel)

        return Onderdeel.entries.firstOrNull { it.omvat(padOnderRoot) }
    }

    /**
     * De profielen waarin de beheerpoort zonder token open mag staan, zodat een lokale
     * opstelling en de tests zonder geheim werken. Een exacte allowlist, net als bij de
     * transport-validators: een samengesteld profiel (`dev,demo`) valt erbuiten en blijft
     * dicht.
     */
    val PROFIELEN_ZONDER_TOKEN = setOf("dev", "test")

    /** Alert-token in de log als er buiten dev/test geen token voor de meetgegevens is; die zijn dan dicht. */
    const val TOKEN_ONTBREEKT = "BEHEERPOORT_ZONDER_TOKEN"

    /** Alert-token in de log als een verzoek zonder geldig token kwam. */
    const val GEWEIGERD = "BEHEERPOORT_GEWEIGERD"

    /** Alert-token in de log als een zelfgekozen token buiten dev/test te kort is en dus niet geldt. */
    const val TOKEN_TE_KORT = "BEHEERPOORT_TOKEN_TE_KORT"

    /**
     * Minimale lengte van een token dat niet van het platform komt (`BEHEERPOORT_EXTRA_TOKEN`,
     * `BEHEERPORTAAL_TOKEN` en `BEHEERPORTAAL_TOKEN_VOLGEND`). Pogingen worden niet begrensd, dus een
     * kort token is te raden door alles wat het netwerk doorlaat. Het token van
     * het platform valt hier buiten: dat kiest het platform, willekeurig.
     */
    const val MINIMALE_LENGTE_EIGEN_TOKEN = 32

    private const val SCHEMA = "Bearer "

    /**
     * De geconfigureerde tokens zoals de poort ze gebruikt: zonder witruimte eromheen, en zonder
     * de tokens waar niets van overblijft. Een geheim dat met een newline is aangemaakt (`echo`
     * zonder `-n`) zou anders nooit gelijk zijn aan wat de scraper stuurt, en een token van alleen
     * spaties zou de poort sluiten zonder [TOKEN_ONTBREEKT] in de log.
     */
    fun ingesteld(tokens: Collection<String?>): List<String> =
        tokens.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.distinct()

    /** Geldt dit zelfgekozen token niet omdat het te kort is? Dan hoort [TOKEN_TE_KORT] in de log. */
    fun teKort(eigenToken: String?, profiel: String): Boolean {
        val token = ingesteld(listOf(eigenToken)).firstOrNull() ?: return false

        return token.length < MINIMALE_LENGTE_EIGEN_TOKEN && profiel !in PROFIELEN_ZONDER_TOKEN
    }

    /** Is het onderdeel waar [tokens] voor gelden dicht omdat er geen token is? */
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

        return welk(geheimen, authorization) != null
    }

    /**
     * Welk van de [geheimen] (al [ingesteld]) de `Authorization`-header draagt, als index; `null`
     * als geen. Zo kan de log zeggen wélk token toegang gaf, zonder de waarde te noemen.
     */
    fun welk(geheimen: List<String>, authorization: String?): Int? {
        val aangeboden = bearer(authorization)?.toByteArray() ?: return null

        // Constante tijd per token, en elk token vergeleken: een vergelijking die bij het eerste
        // verschil of het eerste goede token stopt, verraadt via de looptijd hoeveel van een gok
        // klopt, en welk token het was.
        return geheimen.foldIndexed(null as Int?) { i, gevonden, geheim ->
            if (MessageDigest.isEqual(aangeboden, geheim.toByteArray())) i else gevonden
        }
    }

    /** Het token uit een `Authorization: Bearer <token>`-header; het schema is hoofdletterongevoelig (RFC 9110 11.1). */
    private fun bearer(authorization: String?): String? {
        if (authorization == null || authorization.length <= SCHEMA.length) return null

        if (!authorization.regionMatches(0, SCHEMA, 0, SCHEMA.length, ignoreCase = true)) return null

        return authorization.substring(SCHEMA.length)
    }
}
