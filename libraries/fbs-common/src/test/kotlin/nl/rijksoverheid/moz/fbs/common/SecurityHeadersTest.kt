package nl.rijksoverheid.moz.fbs.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class SecurityHeadersTest {

    private val strikt = "default-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

    private val cspBijlage =
        "default-src 'none'; img-src 'self'; object-src 'self'; base-uri 'none'; " +
            "form-action 'none'; frame-ancestors 'self'"

    private fun csp(pad: String, root: String = "/q") =
        SecurityHeaders.voorPad(pad, root).getValue(SecurityHeaders.CONTENT_SECURITY_POLICY)

    // Exacte waarden: internet.nl en de NCSC-baseline toetsen op deze strings, dus een
    // wijziging hier moet een bewuste zijn en niet uit een refactor volgen.
    @Test
    fun `een API-pad krijgt de volledige baseline`() {
        val headers = SecurityHeaders.voorPad("/api/v1/berichten", "/q")

        assertEquals(
            mapOf(
                "Strict-Transport-Security" to "max-age=31536000; includeSubDomains; preload",
                "X-Frame-Options" to "DENY",
                "X-Content-Type-Options" to "nosniff",
                "Content-Security-Policy" to strikt,
                "Referrer-Policy" to "no-referrer",
            ),
            headers,
        )
    }

    @Test
    fun `Cache-Control zit niet in de vaste set, want die kan per endpoint verschillen`() {
        assertTrue(SecurityHeaders.CACHE_CONTROL !in SecurityHeaders.voorPad("/api/v1/berichten", "/q").keys)
        assertEquals("no-store", SecurityHeaders.CACHE_CONTROL_DEFAULT)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/q", "/q/health", "/q/swagger-ui/index.html", "/q/dev-ui/welcome"])
    fun `beheerpaden houden alleen de clickjacking-bescherming in de CSP`(pad: String) {
        assertEquals("frame-ancestors 'none'", csp(pad))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/v1/berichten", "/openapi.json", "/", "/qux", "/q-beheer", "/quux/q/health"])
    fun `alles buiten het beheerpad krijgt de strenge CSP`(pad: String) {
        assertEquals(strikt, csp(pad))
    }

    // De segmentgrens is de hele reden dat dit geen startsWith is: `/qux` begint met `/q`
    // maar is een ander pad. Zonder de grens zou dat stilzwijgend de losse policy krijgen.
    @ParameterizedTest
    @CsvSource(
        "/beheer,      /beheer,          true",
        "/beheer/,     /beheer,          true",
        "/beheer/x,    /beheer,          true",
        "/beheerder,   /beheer,          false",
        "/q/health,    /q/,              true",
        "/api,         /q,               false",
    )
    fun `de beheerpad-grens loopt op een segment, niet op een prefix`(pad: String, root: String, verwachtBeheerpad: Boolean) {
        val verwacht = if (verwachtBeheerpad) "frame-ancestors 'none'" else strikt

        assertEquals(verwacht, csp(pad.trim(), root.trim()))
    }

    // Een lege of `/`-root zou anders élk pad als beheerpad aanmerken en de strenge CSP
    // overal uitschakelen — de gevaarlijkste denkbare uitkomst van deze functie.
    @ParameterizedTest
    @ValueSource(strings = ["", "/"])
    fun `een lege of root-only beheerpad zet de strenge CSP niet overal uit`(root: String) {
        assertEquals(strikt, csp("/api/v1/berichten", root))
        assertEquals(strikt, csp("/", root))
    }

    // Quarkus' eigen default voor `quarkus.http.non-application-root-path` is `q`, zónder
    // leidende slash. Zonder de omzetting hieronder vergelijk je `/q/health` met `q`, valt
    // elk beheerpad aan de strenge kant, en levert dat een lege Swagger UI op zonder dat
    // iets een fout meldt — precies de stille uitkomst waar geen enkele andere test op valt.
    @ParameterizedTest
    @CsvSource(
        "/,        q,         /q",
        "/,        /q,        /q",
        "'',       q,         /q",
        "/app,     q,         /app/q",
        "/app/,    q,         /app/q",
        "/app,     /q,        /q",
        "/,        q/,        /q",
        "/,        beheer,    /beheer",
    )
    fun `een relatieve beheerpad-root wordt absoluut gemaakt onder het root-pad`(rootPad: String, ruw: String, verwacht: String) {
        assertEquals(verwacht, SecurityHeaders.beheerpadRoot(rootPad.trim(), ruw.trim()))
    }

    // Een lege beheerpad-root mag nooit het root-pad zelf opleveren: `/app/` als root laat
    // élk pad eronder hangen, waarmee de hele API de losse policy krijgt. Dat is de
    // omgekeerde fout van een gemiste Swagger UI, en de gevaarlijke van de twee.
    @ParameterizedTest
    @CsvSource(
        "/app,   ''",
        "/app,   /",
        "/,      ''",
        "/,      /",
        "'',     ''",
    )
    fun `een lege beheerpad-root laat de hele API niet aan de losse kant vallen`(rootPad: String, ruw: String) {
        val root = SecurityHeaders.beheerpadRoot(rootPad.trim(), ruw.trim().trim('\''))

        assertEquals(strikt, csp("/app/api/v1/berichten", root))
        assertEquals(strikt, csp("/api/v1/berichten", root))
        assertEquals(strikt, csp("/", root))
    }

    @Test
    fun `de omgezette root maakt het beheerpad ook echt herkenbaar`() {
        val root = SecurityHeaders.beheerpadRoot("/", "q")

        assertEquals("frame-ancestors 'none'", csp("/q/health", root))
        assertEquals(strikt, csp("/api/v1/berichten", root))
    }

    @Test
    fun `een inline-bijlage mag door de eigen berichtenbox ingesloten worden`() {
        assertEquals(
            mapOf("X-Frame-Options" to "SAMEORIGIN", "Content-Security-Policy" to cspBijlage),
            SecurityHeaders.voorInlineBijlage("inline"),
        )
    }

    // De naam-parameters horen de beslissing niet te veranderen: de dispositie is `inline`,
    // en wat erachter staat is de bestandsnaam.
    @Test
    fun `een inline-bijlage met bestandsnaam telt net zo goed`() {
        val waarde = "inline; filename=\"aanslag.pdf\"; filename*=UTF-8''aanslag.pdf"

        assertEquals("SAMEORIGIN", SecurityHeaders.voorInlineBijlage(waarde)?.get("X-Frame-Options"))
    }

    // Alles wat niet als download getoond wordt, valt terug op de gewone headers — er is
    // dan niets te tonen en dus ook niets te framen. `null` betekent: laat staan wat er staat.
    // `INLINE`, `inline ;` en `" inline"` zijn volgens RFC 6266 legale schrijfwijzen die we
    // bewust níét accepteren: de waarde die hier gelezen wordt is er één die we zelf zetten,
    // altijd in precies deze vorm. Alles daarbuiten valt terug op `DENY` — de veilige kant.
    // `attachment; filename="inline; x"` staat erbij omdat een bestandsnaam de dispositie
    // niet mag kunnen vervalsen.
    @ParameterizedTest
    @ValueSource(
        strings = [
            "attachment",
            "attachment; filename=\"kwaad.html\"",
            "attachment; filename=\"inline; x\"",
            "ATTACHMENT",
            "INLINE",
            " inline",
            "inline ",
            "inline ; filename=\"a.pdf\"",
            "inlineaardig",
        ],
    )
    fun `alles wat geen inline-dispositie is houdt de gewone frame-headers`(dispositie: String) {
        assertEquals(null, SecurityHeaders.voorInlineBijlage(dispositie))
    }

    // De kale puntkomma is de ondergrens van wat wél telt; zonder deze test is dat gedrag
    // ongedocumenteerd.
    @Test
    fun `een dispositie met een kale puntkomma telt nog als inline`() {
        assertEquals("SAMEORIGIN", SecurityHeaders.voorInlineBijlage("inline;")?.get("X-Frame-Options"))
    }

    @Test
    fun `zonder dispositie verandert er niets`() {
        assertEquals(null, SecurityHeaders.voorInlineBijlage(null))
        assertEquals(null, SecurityHeaders.voorInlineBijlage(""))
    }

    // De versmalling raakt precies twee headers; de rest van de baseline hoort te blijven
    // staan. Zou hier ooit `nosniff` of HSTS tussen sluipen, dan overschrijft dit pad ze.
    @Test
    fun `de versmalling raakt alleen de twee frame-headers`() {
        assertEquals(
            setOf(SecurityHeaders.X_FRAME_OPTIONS, SecurityHeaders.CONTENT_SECURITY_POLICY),
            SecurityHeaders.voorInlineBijlage("inline")?.keys,
        )
    }

    // `'self'` en `'none'` zijn de enige waarden die de internet.nl-toets voor
    // frame-ancestors accepteert; een benoemde origin zou daar doorheen vallen.
    @Test
    fun `de bijlage-policy blijft binnen wat de toets accepteert en voert geen script uit`() {
        val csp = SecurityHeaders.voorInlineBijlage("inline")?.getValue(SecurityHeaders.CONTENT_SECURITY_POLICY)!!

        assertTrue(csp.contains("frame-ancestors 'self'"), csp)
        assertTrue(csp.contains("default-src 'none'"), csp)
        assertTrue(!csp.contains("script-src"), "geen script-src, dus default-src 'none' geldt: $csp")
        assertTrue(!csp.contains("https://"), "geen benoemde origin: $csp")
    }

    @Test
    fun `de headernamen zijn de namen die de functie ook echt teruggeeft`() {
        val namen = SecurityHeaders.voorPad("/api/v1/berichten", "/q").keys

        assertEquals(
            setOf(
                SecurityHeaders.STRICT_TRANSPORT_SECURITY,
                SecurityHeaders.X_FRAME_OPTIONS,
                SecurityHeaders.X_CONTENT_TYPE_OPTIONS,
                SecurityHeaders.CONTENT_SECURITY_POLICY,
                SecurityHeaders.REFERRER_POLICY,
            ),
            namen,
        )
    }

    private val webapp =
        "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
            "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'"

    private val apiPaden = listOf("/api", "/openapi.json")

    private fun webappCsp(pad: String) =
        SecurityHeaders.voorWebapp(pad, "/q", apiPaden).getValue(SecurityHeaders.CONTENT_SECURITY_POLICY)

    @ParameterizedTest
    @ValueSource(strings = ["/", "/index.html", "/stelsel", "/stelsel/magazijnen", "/assets/index-abc.js", "/apis", "/qr"])
    fun `een scherm van de webapp krijgt de webapp-policy`(pad: String) {
        assertEquals(webapp, webappCsp(pad))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api", "/api/v1/stelsel", "/openapi.json"])
    fun `een API-pad van een webapp-dienst houdt de strenge policy`(pad: String) {
        assertEquals(strikt, webappCsp(pad))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/q", "/q/health/ready"])
    fun `het beheerpad van een webapp-dienst houdt zijn eigen policy`(pad: String) {
        assertEquals("frame-ancestors 'none'", webappCsp(pad))
    }

    @Test
    fun `zonder API-paden is alles buiten het beheerpad webapp`() {
        assertEquals(webapp, SecurityHeaders.voorWebapp("/api/v1/x", "/q", emptyList()).getValue("Content-Security-Policy"))
    }

    @Test
    fun `de webapp-policy laat niets inline en niets van elders toe`() {
        assertTrue("unsafe" !in webapp)
        assertTrue("frame-ancestors 'none'" in webapp)
        assertTrue("object-src 'none'" in webapp)
    }

    @Test
    fun `de webapp-policy verandert de andere headers niet`() {
        val webappHeaders = SecurityHeaders.voorWebapp("/", "/q", apiPaden)
        val apiHeaders = SecurityHeaders.voorPad("/", "/q")

        assertEquals(apiHeaders - "Content-Security-Policy", webappHeaders - "Content-Security-Policy")
    }

    @Test
    fun `alleen de ontwikkelserver mag inline script en style`() {
        val ontwikkel = SecurityHeaders.voorWebapp("/", "/q", apiPaden, ontwikkelserver = true)
            .getValue("Content-Security-Policy")

        assertTrue("script-src 'self' 'unsafe-inline'" in ontwikkel)
        assertTrue("style-src 'self' 'unsafe-inline'" in ontwikkel)
        assertTrue("frame-ancestors 'none'" in ontwikkel)
        assertEquals(webapp, webappCsp("/"))
    }

    @Test
    fun `ook op de ontwikkelserver houdt de API de strenge policy`() {
        assertEquals(
            strikt,
            SecurityHeaders.voorWebapp("/api/v1/x", "/q", apiPaden, ontwikkelserver = true).getValue("Content-Security-Policy"),
        )
    }

    // Onder het beheerpad geeft voorPad de soepele policy van Swagger UI; een API daar hoort die niet te krijgen.
    @Test
    fun `een API onder het beheerpad krijgt de strenge policy`() {
        val headers = SecurityHeaders.voorApi()

        assertEquals(SecurityHeaders.voorPad("/api/v1/berichten", "/q"), headers)
        assertTrue(headers.getValue(SecurityHeaders.CONTENT_SECURITY_POLICY).startsWith("default-src 'none'"))
    }
}
