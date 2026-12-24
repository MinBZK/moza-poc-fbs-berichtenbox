package nl.rijksoverheid.moz.fbs.common.exception

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.ws.rs.BadRequestException
import jakarta.ws.rs.InternalServerErrorException
import jakarta.ws.rs.NotAcceptableException
import jakarta.ws.rs.NotAllowedException
import jakarta.ws.rs.NotFoundException
import jakarta.ws.rs.NotSupportedException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.kern.exception.FrameworkfoutDetail
import org.jboss.resteasy.reactive.ResteasyReactiveClientProblem
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import java.text.MessageFormat
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

class ProblemExceptionMapperTest {

    private val mapper = ProblemExceptionMapper()

    private val JANEE_PER_VELD = object : TypeReference<Map<String, Map<String, Boolean>>>() {}

    private val julLogger: Logger = Logger.getLogger(ProblemExceptionMapper::class.java.name)
    private val records = mutableListOf<LogRecord>()
    private val handler = object : Handler() {
        override fun publish(record: LogRecord) {
            records.add(record)
        }
        override fun flush() {}
        override fun close() {}
    }

    @BeforeEach
    fun installHandler() {
        julLogger.addHandler(handler)
        julLogger.level = Level.ALL
        records.clear()
    }

    @AfterEach
    fun removeHandler() {
        julLogger.removeHandler(handler)
    }

    @Test
    fun `behoudt 4xx detail zodat client weet wat er mis is`() {
        val response = mapper.toResponse(BadRequestException("bericht niet leesbaar"))

        assertEquals(400, response.status)
        val problem = response.entity as Problem
        assertEquals(400, problem.status)
        assertEquals("Bad Request", problem.title)
        assertEquals("bericht niet leesbaar", problem.detail)
        // 4xx krijgt een correlation-id voor support-traceability (zonder detail te maskeren).
        assertNotNull(problem.instance)
        assertTrue(problem.instance!!.toString().startsWith("urn:uuid:"))
    }

    @Test
    fun `saneert stacktrace-achtige 4xx detail`() {
        val response = mapper.toResponse(
            BadRequestException("Input fout at nl.rijksoverheid.moz.Foo.bar(Foo.kt:42) op regel 5"),
        )

        val problem = response.entity as Problem
        assertFalse(problem.detail!!.contains("Foo.kt:42"), "file+line moet weg: ${problem.detail}")
        assertFalse(problem.detail.contains("at nl.rijksoverheid"), "frame moet weg: ${problem.detail}")
    }

    @Test
    fun `maskeert 5xx detail en voegt correlation-id toe`() {
        val response = mapper.toResponse(InternalServerErrorException("SELECT * FROM users; stacktrace lek"))

        assertEquals(500, response.status)
        val problem = response.entity as Problem
        assertEquals(500, problem.status)
        assertNotEquals("SELECT * FROM users; stacktrace lek", problem.detail)
        assertNotNull(problem.detail)
        assertTrue(problem.detail!!.contains("errorId"))
        assertNotNull(problem.instance)
        assertTrue(problem.instance!!.toString().startsWith("urn:uuid:"))
    }

    @Test
    fun `geeft 4xx een correlation-id in instance voor support-traceability`() {
        val response = mapper.toResponse(BadRequestException("ongeldig"))

        val problem = response.entity as Problem
        // 4xx krijgt een errorId zodat support een concrete request kan terugvinden bij klacht.
        // Detail wordt niet gemaskeerd (zoals bij 5xx) — "ongeldig" blijft zichtbaar.
        assertEquals("ongeldig", problem.detail)
        assertNotNull(problem.instance)
    }

    @Test
    fun `4xx-log bevat GEEN exception-message (PII-protectie)`() {
        // Borgt de Round 9-fix: 4xx-log laat exception.message bewust weg
        // omdat FoutBeschrijving.saneer geen niet-numerieke PII (namen, e-mail)
        // dekt. Refactor die `infov(... exception.message ...)` terugzet zou
        // BSN/namen in applicatielog laten lekken — deze test vangt dat.
        val piiMessage = "Ontvanger Jan de Vries (jan@example.nl) ongeldig"

        mapper.toResponse(BadRequestException(piiMessage))

        val infoRecords = records.filter { it.level == Level.INFO }
        assertTrue(infoRecords.isNotEmpty(), "verwacht 1 info-regel voor 4xx")
        // `infov` gebruikt MessageFormat-stijl (`{0}`), niet printf.
        val output = infoRecords.joinToString("\n") { rec ->
            rec.parameters?.let { runCatching { MessageFormat.format(rec.message, *it) }.getOrDefault(rec.message) }
                ?: rec.message
        }
        assertFalse(
            output.contains(piiMessage),
            "PII-message mag NIET in 4xx-log staan — gevonden: $output",
        )
        assertFalse(
            output.contains("jan@example.nl"),
            "e-mail PII mag NIET in 4xx-log — gevonden: $output",
        )
        assertTrue(
            output.contains("BadRequestException"),
            "type-correlatie moet aanwezig zijn — gevonden: $output",
        )
        assertTrue(
            output.contains("errorId"),
            "errorId-correlatie moet aanwezig zijn — gevonden: $output",
        )
    }

    @Test
    fun `de 4xx-stack staat op debug, met de types maar geen message van de keten`() {
        // Zo komt een kapotte JSON-body binnen: een 400 met de Jackson-fout als cause, en die
        // melding citeert de aangeboden invoer.
        val jsonFout = jacksonFout("""{"ontvanger": x999993653}""", Any::class.java)
        val exception = BadRequestException("Ontvanger Jan de Vries ongeldig", jsonFout)

        mapper.toResponse(exception)

        assertNull(records.single { it.level == Level.INFO }.thrown, "de info-regel draagt geen stack")

        val thrown = records.single { it.level == Level.FINE }.thrown
        assertNotNull(thrown, "de stack moet in LogRecord.thrown blijven staan")
        val weergave = thrown.stackTraceToString()

        assertTrue(jsonFout.message!!.contains("999993653"), "Jackson citeert het token: ${jsonFout.message}")

        listOf("Jan de Vries", "99999365").forEach { fragment ->
            assertFalse(weergave.contains(fragment), "'$fragment' hoort niet in de applicatielog: $weergave")
        }

        assertTrue(weergave.contains(jsonFout.javaClass.name), weergave)
    }

    @Test
    fun `een 4xx met een Jackson-fout als cause noemt veld en positie, niet de waarde`() {
        val jsonFout = jacksonFout("""{"ontvanger": {"waarde": "999993653"}}""", JANEE_PER_VELD)

        mapper.toResponse(BadRequestException(jsonFout))

        val rec = records.single { it.level == Level.INFO }
        val regel = MessageFormat.format(rec.message, *rec.parameters)

        assertTrue(regel.contains("veld=ontvanger.waarde, positie=1:"), regel)
        assertTrue(regel.contains("foutcode=ONGELDIG_VERZOEK"), regel)
        assertFalse(regel.contains("99999"), regel)
    }

    private fun jacksonFout(json: String, type: Any): JsonProcessingException = runCatching {
        when (type) {
            is Class<*> -> ObjectMapper().readValue(json, type)
            is TypeReference<*> -> ObjectMapper().readValue(json, type)
            else -> error("onbekend type")
        }
    }.exceptionOrNull() as JsonProcessingException

    @Test
    fun `5xx-log bevat GEEN exception-message (PII-protectie consistent met 4xx)`() {
        // Round 11 L1: 5xx-tak laat nu OOK exception.message weg uit de
        // log-regel. Stack-trace blijft via 1e arg. Cause-type wordt 2e
        // correlatie-handvat naast errorId.
        val piiMessage = "Upstream-fout voor Jan de Vries en BSN 999993653"

        mapper.toResponse(InternalServerErrorException(piiMessage))

        val errorRecords = records.filter { it.level == Level.SEVERE }
        assertTrue(errorRecords.isNotEmpty(), "verwacht 1 error-regel voor 5xx")
        // errorf formatteert eager — rec.message is al-gerenderd.
        val output = errorRecords.joinToString("\n") { it.message }
        assertFalse(
            output.contains(piiMessage),
            "PII-message mag NIET in 5xx-log staan — gevonden: $output",
        )
        assertFalse(
            output.contains("Jan de Vries"),
            "naam-PII mag niet in 5xx-log — gevonden: $output",
        )
        assertFalse(output.contains("999993653"), "BSN mag niet in 5xx-log — gevonden: $output")
        assertTrue(
            output.contains("InternalServerErrorException"),
            "type-correlatie moet aanwezig zijn — gevonden: $output",
        )
    }

    @Test
    fun `de stacktrace in de 5xx-log draagt de types, maar geen enkele message`() {
        val exception = InternalServerErrorException(
            "Upstream-fout voor Jan de Vries",
            java.io.IOException("antwoord bevatte BSN 999993653"),
        )

        mapper.toResponse(exception)

        val thrown = records.single { it.level == Level.SEVERE }.thrown
        assertNotNull(thrown, "de stack moet in LogRecord.thrown blijven staan")
        val weergave = thrown.stackTraceToString()

        listOf("Jan de Vries", "999993653").forEach { fragment ->
            assertFalse(weergave.contains(fragment), "'$fragment' hoort niet in de applicatielog: $weergave")
        }

        assertTrue(weergave.contains("InternalServerErrorException"), weergave)
        assertTrue(weergave.contains("java.io.IOException"), weergave)
    }

    @Test
    fun `4xx-log format-spec correct met 7 args (errorId, type, cause, foutcode, veld, positie)`() {
        // Pin het exacte log-format zodat een uitbreiding zichtbaar wordt in diff-review.
        // Aggregator-parsers die op positionele velden ankerden zien een format-wijziging.
        mapper.toResponse(BadRequestException("ongeldig"))

        val rec = records.filter { it.level == Level.INFO }.first()
        assertEquals(
            "Client error {0} (errorId={1}, type={2}, cause={3}, foutcode={4}, veld={5}, positie={6})",
            rec.message,
            "Format-spec wijziging vereist update van log-aggregator-config",
        )
        assertEquals(7, rec.parameters!!.size, "Format-spec verwacht 7 args")
        assertEquals(listOf("ONGELDIG_VERZOEK", "geen", "onbekend"), rec.parameters!!.drop(4))
    }

    @Test
    fun `5xx-log format pin met cause-veld zichtbaar`() {
        // Pin 5xx-format-shape na Round 11 L1: errorf gebruikt printf en
        // formatteert eager — `rec.message` bevat al-gerenderd resultaat.
        // Borgt dat het cause-veld in de log-output staat (refactor die
        // het weghaalt zou aggregator-parsers breken).
        mapper.toResponse(InternalServerErrorException("test"))

        val rec = records.filter { it.level == Level.SEVERE }.first()
        assertTrue(
            rec.message.contains("Server error 500"),
            "shape moet status bevatten — gevonden: ${rec.message}",
        )
        assertTrue(
            rec.message.contains("type=InternalServerErrorException"),
            "type-veld vereist — gevonden: ${rec.message}",
        )
        assertTrue(
            rec.message.contains("cause="),
            "cause-veld vereist — gevonden: ${rec.message}",
        )
    }

    @Test
    fun `5xx-log format pin exact veld-volgorde (symmetrisch met 4xx)`() {
        // Round 12 M4: maakt 5xx-pin symmetrisch met 4xx-pin (regel 167-172).
        // 4xx kan exact `rec.message` matchen (MessageFormat is lazy).
        // 5xx printf eager-formatteert; we kunnen geen template terug-halen.
        // Wel kunnen we de exacte volgorde + scheidings-tokens pinnen via
        // regex die label= waarde paren in vaste volgorde verwacht.
        // Refactor die `cause`/`type` herordent of weghaalt slaat aggregator-
        // queries kapot die op deze positionele anker-volgorde zoeken.
        mapper.toResponse(InternalServerErrorException("test"))

        val rec = records.filter { it.level == Level.SEVERE }.first()
        val patroon = Regex(
            """^Server error 500 \(errorId=[0-9a-f-]+, type=InternalServerErrorException, cause=[A-Za-z]+, ontvangenStatus=500\)$""",
        )
        assertTrue(
            patroon.matches(rec.message),
            "5xx-format-shape geschonden — verwacht 'Server error <status> (errorId=<uuid>, type=<class>, cause=<class>, ontvangenStatus=<status>)' — gevonden: ${rec.message}",
        )
        assertNotNull(
            rec.thrown,
            "throwable moet in LogRecord.thrown — anders is stack-trace verloren in pipelines die op `thrown` filteren",
        )
    }

    @Test
    fun `4xx-instance is identiek aan errorId in de logregel (support-correlatie)`() {
        // Borgt dat de `urn:uuid:<id>` die de client als Problem.instance terugkrijgt
        // exact dezelfde correlatie-id is als die in de server-logregel staat. Een
        // refactor die voor log en response losse UUID's genereert breekt support-
        // tracering en wordt door deze test gevangen.
        val response = mapper.toResponse(BadRequestException("ongeldig"))

        val problem = response.entity as Problem
        val rec = records.first { it.level == Level.INFO }
        // `infov` levert positionele params: {1} is de errorId.
        val errorIdUitLog = rec.parameters!![1].toString()
        assertEquals("urn:uuid:$errorIdUitLog", problem.instance!!.toString())
    }

    @Test
    fun `5xx-instance is identiek aan errorId in log en detail (support-correlatie)`() {
        val response = mapper.toResponse(InternalServerErrorException("interne fout"))

        val problem = response.entity as Problem
        val rec = records.first { it.level == Level.SEVERE }
        val errorIdUitLog = Regex("errorId=([0-9a-f-]+)").find(rec.message)!!.groupValues[1]
        // Bij 5xx is het detail bewust gemaskeerd; de correlatie loopt via `instance`
        // (urn:uuid) en dezelfde errorId in de serverlog.
        assertEquals("urn:uuid:$errorIdUitLog", problem.instance!!.toString())
    }

    // --- Allow: een 405 noemt wat wel mag (RFC 9110 §15.5.6) ---

    private fun waeMetAllow(status: Int, allow: String?): WebApplicationException {
        val bouwer = Response.status(status)

        if (allow != null) bouwer.header("Allow", allow)

        return WebApplicationException(bouwer.build())
    }

    @Test
    fun `een Allow op de exceptie gaat mee`() {
        val respons = mapper.toResponse(jakarta.ws.rs.NotAllowedException("GET", *arrayOf("HEAD", "OPTIONS")))

        assertEquals(405, respons.status)
        assertEquals("GET, HEAD, OPTIONS", respons.getHeaderString("Allow"))
    }

    @Test
    fun `alleen methode-tokens gaan mee in Allow`() {
        val respons = mapper.toResponse(waeMetAllow(405, "GET, <script>, post, DELETE"))

        assertEquals("DELETE, GET", respons.getHeaderString("Allow"))
    }

    @Test
    fun `een 405 zonder bruikbare methodes krijgt geen lege Allow`() {
        assertNull(mapper.toResponse(waeMetAllow(405, null)).getHeaderString("Allow"))
        assertNull(mapper.toResponse(waeMetAllow(405, "<script>")).getHeaderString("Allow"))
    }

    // Alleen bij 405 betekent Allow iets; bij een andere status hoort hij er niet.
    @Test
    fun `een andere status neemt Allow niet over`() {
        assertNull(mapper.toResponse(waeMetAllow(404, "GET")).getHeaderString("Allow"))
    }

    // --- Retry-After: alleen een eigen, begrensde waarde gaat mee ---

    /**
     * Een doorgegeven upstream-fout draagt de header van díé upstream. Zonder grens bepaalt een
     * throttlende upstream hoe lang ónze afnemers wegblijven — een week is geen theoretische
     * waarde, dat is wat een overbelaste dienst kan sturen.
     */
    @Test
    fun `een buitensporige Retry-After van upstream gaat niet mee`() {
        val respons = mapper.toResponse(waeMetRetryAfter(503, "604800"))

        assertNull(respons.getHeaderString("Retry-After"))
    }

    @Test
    fun `een redelijke Retry-After gaat mee`() {
        val respons = mapper.toResponse(waeMetRetryAfter(503, "30"))

        assertEquals("30", respons.getHeaderString("Retry-After"))
    }

    /**
     * `getHeaderString` voegt gelijknamige headers samen met een komma, en RFC 9110 staat ook een
     * HTTP-datum toe. Beide breken het `type: integer` dat de spec declareert.
     */
    @ParameterizedTest
    @ValueSource(strings = ["30,60", "Wed, 21 Oct 2026 07:28:00 GMT", "", "-1", "dertig"])
    fun `een niet-numerieke of negatieve Retry-After gaat niet mee`(waarde: String) {
        val respons = mapper.toResponse(waeMetRetryAfter(503, waarde))

        assertNull(respons.getHeaderString("Retry-After"))
    }

    @Test
    fun `een 5xx zonder Retry-After krijgt er geen`() {
        val respons = mapper.toResponse(WebApplicationException(Response.status(503).build()))

        assertNull(respons.getHeaderString("Retry-After"))
    }

    // Een 429 zonder Retry-After laat de afnemer raden wanneer opnieuw proberen zin heeft.
    @Test
    fun `een 4xx draagt zijn Retry-After ook over`() {
        val respons = mapper.toResponse(waeMetRetryAfter(429, "30"))

        assertEquals(429, respons.status)
        assertEquals("30", respons.getHeaderString("Retry-After"))
    }

    @Test
    fun `een 4xx van upstream met een buitensporige Retry-After krijgt er geen`() {
        val respons = mapper.toResponse(waeMetRetryAfter(429, "604800"))

        assertNull(respons.getHeaderString("Retry-After"))
    }

    /**
     * De grens beschermt tegen de waarde van een upstream. Een eigen aanwijzing kiezen we zelf, en
     * die mag langer zijn: de tijd tot een sessie verloopt, ligt al snel boven de vijf minuten.
     */
    @ParameterizedTest(name = "status {0}")
    @ValueSource(ints = [429, 503])
    fun `een eigen aanwijzing boven de grens gaat wel mee`(status: Int) {
        val fout = FbsFoutException(Foutcode.TE_VEEL_SESSIES, Response.Status.fromStatusCode(status), "vol", retryAfterSeconden = 900)

        assertEquals("900", mapper.toResponse(fout).getHeaderString("Retry-After"))
    }

    @Test
    fun `een negatieve eigen aanwijzing gaat niet mee`() {
        val fout = FbsFoutException(Foutcode.TE_VEEL_SESSIES, Response.Status.TOO_MANY_REQUESTS, "vol", retryAfterSeconden = -1)

        assertNull(mapper.toResponse(fout).getHeaderString("Retry-After"))
    }

    @Test
    fun `een FbsFoutException levert zijn eigen kenmerk`() {
        val fout = FbsFoutException(Foutcode.BERICHT_VERWIJDERD, Response.Status.GONE, "weg")

        val problem = mapper.toResponse(fout).entity as Problem

        assertEquals(Foutcode.BERICHT_VERWIJDERD.uri, problem.type)
    }

    @Test
    fun `een FbsFoutException op een 5xx houdt zijn kenmerk ondanks de maskering`() {
        val fout = FbsFoutException(Foutcode.KETEN_FOUT, Response.Status.BAD_GATEWAY, "magazijn stuk")

        val problem = mapper.toResponse(fout).entity as Problem

        assertEquals(Foutcode.KETEN_FOUT.uri, problem.type)
        assertFalse(problem.detail!!.contains("magazijn stuk"), "5xx-detail hoort gemaskeerd te blijven")
    }

    @Test
    fun `het detail van een 5xx sluit aan op zijn kenmerk`() {
        // Zonder dit zegt een 503 in zijn `type` "haal opnieuw op" en in zijn `detail`
        // "onverwachte interne fout, bel support" — een afnemer die het detail toont, laat de
        // gebruiker dan precies het verkeerde doen.
        val fout = FbsFoutException(Foutcode.OPHALEN_MISLUKT, Response.Status.SERVICE_UNAVAILABLE, "ophaling strandde")

        val problem = mapper.toResponse(fout).entity as Problem

        assertEquals(Foutcode.OPHALEN_MISLUKT.uitleg, problem.detail)
        assertFalse(problem.detail!!.contains("ophaling strandde"), "de exception-message hoort gemaskeerd te blijven")
    }

    @Test
    fun `een 5xx zonder eigen kenmerk houdt het generieke masker`() {
        val problem = mapper.toResponse(InternalServerErrorException("interne details")).entity as Problem

        assertEquals(Foutcode.INTERNE_FOUT.uitleg, problem.detail)
    }

    @Test
    fun `een fout met een 2xx-status wordt geen geslaagd antwoord`() {
        // Jakarta weigert een 2xx in een WebApplicationException niet, en zonder clamp zou hier
        // een `200 OK` met een foutkenmerk uit komen.
        val fout = FbsFoutException(Foutcode.BERICHT_VERWIJDERD, Response.Status.OK, "weg")

        val respons = mapper.toResponse(fout)

        assertEquals(500, respons.status)
        assertEquals(500, (respons.entity as Problem).status)
    }

    /** Zo meldt de REST-client een antwoord dat hij niet kan lezen, of een redirect die hij niet volgt. */
    @ParameterizedTest
    @ValueSource(ints = [200, 204, 302, 399, 600])
    fun `een doorgegeven antwoord zonder foutstatus is een interne fout`(status: Int) {
        val respons = mapper.toResponse(WebApplicationException("geheim", Response.status(status).build()))
        val problem = respons.entity as Problem

        assertEquals(500, respons.status)
        assertEquals("Internal Server Error", problem.title)
        assertEquals(Foutcode.INTERNE_FOUT.uri, problem.type)
        assertEquals(Foutcode.INTERNE_FOUT.uitleg, problem.detail)
        assertEquals(listOf<Level>(org.jboss.logmanager.Level.ERROR).map { it.intValue() }, records.map { it.level.intValue() })
        assertTrue("ontvangenStatus=$status" in records.single().message, "de log noemt de doorgegeven status niet")
    }

    @Test
    fun `een 404 zonder eigen kenmerk claimt niets over een bericht`() {
        val problem = mapper.toResponse(NotFoundException("pad bestaat niet")).entity as Problem

        assertEquals(Foutcode.NIET_GEVONDEN.uri, problem.type)
    }

    @ParameterizedTest
    @ValueSource(ints = [400, 401, 403, 404, 405, 409, 415, 422, 500, 502, 503, 504])
    fun `geen enkele status levert nog een antwoord zonder kenmerk`(status: Int) {
        val problem = mapper.toResponse(WebApplicationException(Response.status(status).build())).entity as Problem

        assertNotEquals(Problem.ABOUT_BLANK, problem.type)
        assertTrue(problem.type.toString().startsWith("urn:fbs:fout:"), "onverwacht kenmerk ${problem.type}")
    }

    /**
     * Een 404, 405, 406 of 415 komt meestal uit het framework, en diens melding beschrijft zijn eigen
     * werking. Die gaat niet mee; het antwoord krijgt de vaste tekst uit [FrameworkfoutDetail].
     */
    @ParameterizedTest
    @MethodSource("frameworkfouten")
    fun `een frameworkfout krijgt de vaste tekst in plaats van zijn eigen melding`(
        exception: WebApplicationException,
        verwacht: String,
    ) {
        val problem = mapper.toResponse(exception).entity as Problem

        assertEquals(verwacht, problem.detail)
    }

    /**
     * Dezelfde status van elders, zoals een 415 die een dienst van een andere dienst doorgeeft,
     * zegt niets over het verzoek van de afnemer. Die krijgt de vaste tekst dus niet.
     */
    @Test
    fun `een gewone WebApplicationException met een frameworkstatus houdt zijn melding`() {
        val problem = mapper.toResponse(WebApplicationException("magazijn weigerde (415)", 415)).entity as Problem

        assertEquals("magazijn weigerde (415)", problem.detail)
    }

    /**
     * Een weigering van een andere dienst die ongewijzigd doorkomt. De melding van de REST-client
     * noemt onze klasse- en methodenamen, en de sanering haalt die er niet uit.
     */
    @Test
    fun `een doorgegeven fout van een REST-client noemt geen klassenaam`() {
        val fout = NagebootsteClientFout(
            "Received: 'Unsupported Media Type, status code 415' when invoking REST Client method: " +
                "'nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag.MagazijnClient#patchBericht'",
            415,
        )

        val respons = mapper.toResponse(fout)
        val problem = respons.entity as Problem

        assertEquals(415, respons.status)
        assertEquals(DOORGEGEVEN_WEIGERING_DETAIL, problem.detail)
    }

    @Test
    fun `ook een subklasse van een REST-client-fout noemt geen klassenaam`() {
        val problem = mapper.toResponse(AfgeleideClientFout("when invoking REST Client method: 'nl.x.Client#y'", 409))
            .entity as Problem

        assertEquals(DOORGEGEVEN_WEIGERING_DETAIL, problem.detail)
    }

    @Test
    fun `een parameter die niet te converteren is wordt een 400 met de vaste tekst`() {
        val respons = mapper.toResponse(NotFoundException(NumberFormatException("For input string: \"abc\"")))
        val problem = respons.entity as Problem

        assertEquals(400, respons.status)
        assertEquals(400, problem.status)
        assertEquals("Bad Request", problem.title)
        assertEquals(Foutcode.ONGELDIG_VERZOEK.uri, problem.type)
        assertEquals(FrameworkfoutDetail.PARAMETER_ONGELDIG, problem.detail)
    }

    @Test
    fun `een eigen 404 houdt zijn melding`() {
        val fout = FbsFoutException(Foutcode.BERICHT_ONBEKEND, Response.Status.NOT_FOUND, "Bericht niet gevonden")

        val problem = mapper.toResponse(fout).entity as Problem

        assertEquals("Bericht niet gevonden", problem.detail)
    }

    @Test
    fun `de standaardmelding van het framework op een andere status levert geen detail`() {
        val problem = mapper.toResponse(BadRequestException()).entity as Problem

        assertNull(problem.detail)
    }

    /** Zoals `ClientWebApplicationException` van Quarkus: een gewone exception met de markering. */
    private open class NagebootsteClientFout(melding: String, status: Int) :
        WebApplicationException(melding, status), ResteasyReactiveClientProblem

    private class AfgeleideClientFout(melding: String, status: Int) : NagebootsteClientFout(melding, status)

    private fun waeMetRetryAfter(status: Int, waarde: String) =
        WebApplicationException(Response.status(status).header("Retry-After", waarde).build())

    private companion object {

        /** De exceptions zoals Quarkus REST ze gooit, met de tekst die het antwoord hoort te krijgen. */
        @JvmStatic
        fun frameworkfouten(): List<Arguments> = listOf(
            Arguments.of(
                NotFoundException("Unable to find matching target resource method"),
                FrameworkfoutDetail.PAD_ONBEKEND,
            ),
            Arguments.of(
                NotFoundException(NumberFormatException("For input string: \"abc\"")),
                FrameworkfoutDetail.PARAMETER_ONGELDIG,
            ),
            Arguments.of(NotAllowedException("GET"), FrameworkfoutDetail.METHODE_NIET_TOEGESTAAN),
            Arguments.of(
                NotAcceptableException("The accept header value did not match the value in @Produces"),
                FrameworkfoutDetail.ACCEPT_NIET_TE_LEVEREN,
            ),
            Arguments.of(
                NotSupportedException("The content-type header value did not match the value in @Consumes"),
                FrameworkfoutDetail.MEDIATYPE_NIET_ONDERSTEUND,
            ),
        )
    }
}
