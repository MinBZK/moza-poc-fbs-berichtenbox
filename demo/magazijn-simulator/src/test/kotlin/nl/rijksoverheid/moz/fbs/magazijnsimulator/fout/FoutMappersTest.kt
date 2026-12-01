package nl.rijksoverheid.moz.fbs.magazijnsimulator.fout

import com.fasterxml.jackson.core.JsonGenerationException
import com.fasterxml.jackson.core.exc.StreamConstraintsException
import jakarta.validation.ConstraintViolation
import jakarta.validation.ConstraintViolationException
import jakarta.validation.Path
import jakarta.ws.rs.BadRequestException
import jakarta.ws.rs.NotAcceptableException
import jakarta.ws.rs.NotAllowedException
import jakarta.ws.rs.NotFoundException
import jakarta.ws.rs.NotSupportedException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.kern.exception.FrameworkfoutDetail
import nl.rijksoverheid.moz.fbs.magazijnsimulator.api.model.Problem
import nl.rijksoverheid.moz.fbs.magazijnsimulator.magazijn.MagazijnContext
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * De drie mappers die ervoor zorgen dat er nooit iets anders dan `problem+json` naar buiten komt.
 *
 * Twee ervan grijpen op elkaar in: [UncaughtExceptionMapper] staat op `Throwable` en zou zonder de
 * specifiekere [ProblemExceptionMapper] óók elke bewuste 404 opvangen en als 500 doorgeven. Dat is
 * geen theoretisch geval — het is de standaard-mapperkeuze van JAX-RS — en het is onzichtbaar tot
 * een client een 500 krijgt waar een 404 hoorde te staan.
 */
class FoutMappersTest {

    @Test
    fun `een zelfgebouwde problem-response gaat ongewijzigd door`() {
        val response = problemResponse(status = 404, title = "Not Found", detail = "Geen bericht")

        val uitkomst = ProblemExceptionMapper(MagazijnContext()).toResponse(WebApplicationException(response))

        assertSame(response, uitkomst)
    }

    @Test
    fun `een exception van elders krijgt alsnog een problem-body met dezelfde status`() {
        val uitkomst = ProblemExceptionMapper(MagazijnContext()).toResponse(BadRequestException("Header X-Ontvanger ontbreekt"))

        assertEquals(400, uitkomst.status)
        assertEquals(PROBLEM_JSON, uitkomst.mediaType.toString())

        val problem = uitkomst.entity as Problem

        assertEquals("Bad Request", problem.title)
        assertEquals(400, problem.status)
        // Bij een 4xx is de melding juist nuttig: dat is wat de aanroeper nodig heeft om te zien wat
        // er mis is.
        assertEquals("Header X-Ontvanger ontbreekt", problem.detail)
    }

    /**
     * Een 404, 405, 406 of 415 komt meestal uit het framework, en diens melding beschrijft zijn eigen
     * werking. Die gaat niet mee; het antwoord krijgt de vaste tekst die het echte magazijn ook geeft.
     */
    @ParameterizedTest
    @MethodSource("frameworkfouten")
    fun `een frameworkfout krijgt de vaste tekst in plaats van zijn eigen melding`(
        exception: WebApplicationException,
        verwacht: String,
    ) {
        val problem = ProblemExceptionMapper(MagazijnContext()).toResponse(exception).entity as Problem

        assertEquals(verwacht, problem.detail)
    }

    /**
     * Dezelfde status van elders, zoals een 415 die een dienst van een andere dienst doorgeeft,
     * zegt niets over het verzoek van de afnemer. Die krijgt de vaste tekst dus niet.
     */
    @Test
    fun `een gewone WebApplicationException met een frameworkstatus houdt zijn melding`() {
        val problem = ProblemExceptionMapper(MagazijnContext()).toResponse(WebApplicationException("magazijn weigerde (415)", 415)).entity as Problem

        assertEquals("magazijn weigerde (415)", problem.detail)
    }

    @Test
    fun `een parameter die niet te converteren is wordt een 400 met de vaste tekst`() {
        val respons = ProblemExceptionMapper(MagazijnContext()).toResponse(NotFoundException(NumberFormatException("abc")))
        val problem = respons.entity as Problem

        assertEquals(400, respons.status)
        assertEquals(400, problem.status)
        assertEquals("Bad Request", problem.title)
        assertEquals(Foutcode.ONGELDIG_VERZOEK.uri, problem.type)
        assertEquals(FrameworkfoutDetail.PARAMETER_ONGELDIG, problem.detail)
    }

    @Test
    fun `een eigen 404 houdt zijn melding`() {
        val fout = SimulatorFout(Foutcode.NIET_GEVONDEN, Response.Status.NOT_FOUND, "Geen gesimuleerd magazijn met OIN 1")

        val problem = ProblemExceptionMapper(MagazijnContext()).toResponse(fout).entity as Problem

        assertEquals("Geen gesimuleerd magazijn met OIN 1", problem.detail)
    }

    /** Het beheerpad kiest geen magazijn; de regel zegt dat dan, in plaats van een leeg veld. */
    @Test
    fun `een clientfout zonder gekozen magazijn noemt dat in de log`() {
        val log = Logvanger().use { logvanger ->
            ProblemExceptionMapper(MagazijnContext()).toResponse(NotFoundException("Geen gesimuleerd magazijn"))
            logvanger.tekst()
        }

        assertTrue(log.contains("foutcode=niet-gevonden, magazijn=geen)"), log)
    }

    /**
     * Een melding die eruitziet als interne toestand hoort een client nooit te bereiken. Aan een
     * exception van elders is niet te zien waar zijn melding vandaan komt, dus dat wordt op vorm
     * beoordeeld.
     */
    @ParameterizedTest
    @ValueSource(
        strings = [
            "java.lang.NullPointerException\n\tat nl.rijksoverheid.Foo.bar(Foo.kt:42)",
            "Fout in BerichtService.kt:118",
            "kapot in Repository.java:9",
        ],
    )
    fun `een melding die naar interne toestand ruikt blijft weg`(melding: String) {
        val problem = ProblemExceptionMapper(MagazijnContext()).toResponse(BadRequestException(melding)).entity as Problem

        assertNull(problem.detail)
    }

    @Test
    fun `een 5xx geeft de melding niet door, ook niet als hij onschuldig lijkt`() {
        val exception = WebApplicationException("kan de database niet bereiken op host db-01", 503)

        val problem = ProblemExceptionMapper(MagazijnContext()).toResponse(exception).entity as Problem

        assertEquals(503, problem.status)
        assertNull(problem.detail)
    }

    @Test
    fun `een onbekende status levert een neutrale titel op in plaats van een lege`() {
        val exception = WebApplicationException(Response.status(499).build())

        val problem = ProblemExceptionMapper(MagazijnContext()).toResponse(exception).entity as Problem

        assertEquals("Error", problem.title)
        assertEquals(499, problem.status)
    }

    @Test
    fun `een onverwachte fout wordt een 500 zonder de melding zelf`() {
        val uitkomst = UncaughtExceptionMapper().toResponse(IllegalStateException("select * from bericht"))

        assertEquals(500, uitkomst.status)
        assertEquals(PROBLEM_JSON, uitkomst.mediaType.toString())

        val problem = uitkomst.entity as Problem

        assertEquals("Internal Server Error", problem.title)
        assertFalse(problem.detail.contains("select * from bericht"))
    }

    /**
     * Het vangnet staat op `Throwable` en niet op `Exception`. Een `Error` gaat anders langs de
     * mapper heen en komt als kale foutpagina naar buiten: zonder `problem+json`, zonder
     * correlatie-id en zonder logregel.
     */
    @Test
    fun `ook een Error krijgt een problem-antwoord`() {
        val uitkomst = UncaughtExceptionMapper().toResponse(StackOverflowError("te diep"))

        assertEquals(500, uitkomst.status)
        assertEquals(PROBLEM_JSON, uitkomst.mediaType.toString())

        val problem = uitkomst.entity as Problem

        assertEquals("Internal Server Error", problem.title)
        assertFalse(problem.detail.contains("te diep"))
    }

    /**
     * Een body die een van Jacksons eigen grenzen overschrijdt — te lang, te diep genest — komt als
     * [StreamConstraintsException] binnen, en die hangt rechtstreeks onder `JsonProcessingException`
     * in plaats van onder `StreamReadException`. Het is nog steeds een leesfout van wat de aanroeper
     * stuurde, dus een 400: het echte magazijn geeft er ook 400 op, en een 500 zou de simulator op
     * zijn foutpad herkenbaar maken.
     */
    @Test
    fun `een body die Jacksons grenzen overschrijdt is een clientfout`() {
        val uitkomst = JsonFoutMapper().toResponse(StreamConstraintsException("String value length exceeds the maximum"))

        assertEquals(400, uitkomst.status)
        assertEquals(PROBLEM_JSON, uitkomst.mediaType.toString())
        assertEquals("Bad Request", (uitkomst.entity as Problem).title)
    }

    /**
     * De andere kant van datzelfde type: een fout bij het *schrijven* van een antwoord is geen
     * clientfout. Als 400 gerapporteerd zou een programmeerfout aan de aanroeper worden
     * toegeschreven, en zou hij niet te onderscheiden zijn van de gesimuleerde weigering die dit
     * magazijn ook kan geven.
     */
    @Test
    fun `een fout bij het schrijven van een antwoord is een serverfout`() {
        val uitkomst = JsonFoutMapper().toResponse(JsonGenerationException("kan niet serialiseren"))

        assertEquals(500, uitkomst.status)

        val problem = uitkomst.entity as Problem

        assertEquals("Internal Server Error", problem.title)
        assertFalse(problem.detail.contains("kan niet serialiseren"))
    }

    /**
     * `instance` is het veld waarmee support een melding terugvindt, en het echte magazijn zet hem
     * op élk foutantwoord. Ontbreekt hij hier, dan is de simulator juist op zijn foutpad te
     * herkennen — precies wat hij niet mag zijn.
     */
    @Test
    fun `elk foutantwoord draagt een correlatie-id in instance`() {
        val antwoorden = listOf(
            ProblemExceptionMapper(MagazijnContext()).toResponse(NotFoundException()),
            UncaughtExceptionMapper().toResponse(IllegalStateException()),
            ConstraintViolationExceptionMapper().toResponse(schendingen("xOntvanger" to "moet aan het patroon voldoen")),
            problemResponse(status = 404, title = "Not Found"),
        )

        antwoorden.forEach { antwoord ->
            val instance = (antwoord.entity as Problem).instance

            assertTrue(
                instance.orEmpty().startsWith("urn:uuid:"),
                "verwacht een urn:uuid-correlatie-id, was: $instance",
            )
        }
    }

    /**
     * Om dezelfde reden als het correlatie-id: het echte magazijn zet op élk foutantwoord een
     * `urn:fbs:fout:`-kenmerk, en de afnemer leest `about:blank` als "dit antwoord komt niet van
     * de keten". Een simulator die dat teruggeeft, spreekt de instructie tegen die hij hoort te
     * demonstreren.
     */
    @Test
    fun `elk foutantwoord draagt een ketenkenmerk in type`() {
        val antwoorden = listOf(
            ProblemExceptionMapper(MagazijnContext()).toResponse(NotFoundException()),
            ProblemExceptionMapper(MagazijnContext()).toResponse(
                SimulatorFout(Foutcode.BERICHT_VERWIJDERD, Response.Status.GONE, "weg"),
            ),
            UncaughtExceptionMapper().toResponse(IllegalStateException()),
            ConstraintViolationExceptionMapper().toResponse(schendingen("xOntvanger" to "moet aan het patroon voldoen")),
            problemResponse(status = 404, title = "Not Found"),
        )

        antwoorden.forEach { antwoord ->
            val type = (antwoord.entity as Problem).type

            assertTrue(
                type.toString().startsWith("urn:fbs:fout:"),
                "verwacht een keten-kenmerk, was: $type",
            )
        }
    }

    @Test
    fun `een throw-site met een eigen kenmerk houdt dat kenmerk`() {
        val fout = SimulatorFout(Foutcode.BERICHT_VERWIJDERD, Response.Status.GONE, "weg")

        val problem = ProblemExceptionMapper(MagazijnContext()).toResponse(fout).entity as Problem

        assertEquals(Foutcode.BERICHT_VERWIJDERD.uri, problem.type)
        assertEquals(410, problem.status)
    }

    @Test
    fun `twee foutantwoorden delen hun correlatie-id niet`() {
        val eerste = (problemResponse(404, "Not Found").entity as Problem).instance
        val tweede = (problemResponse(404, "Not Found").entity as Problem).instance

        assertFalse(eerste == tweede, "elk antwoord hoort zijn eigen id te hebben")
    }

    @Test
    fun `een schending wordt een 400 met veldnaam en melding`() {
        val uitkomst = ConstraintViolationExceptionMapper().toResponse(schendingen("pageSize" to "moet ten hoogste 100 zijn"))

        assertEquals(400, uitkomst.status)
        assertEquals(PROBLEM_JSON, uitkomst.mediaType.toString())
        assertEquals("pageSize: moet ten hoogste 100 zijn", (uitkomst.entity as Problem).detail)
    }

    @Test
    fun `meerdere schendingen komen gescheiden terug`() {
        val uitkomst = ConstraintViolationExceptionMapper().toResponse(
            schendingen("page" to "moet ten minste 0 zijn", "pageSize" to "moet ten hoogste 100 zijn"),
        )

        // Op inhoud en niet op volgorde: `ConstraintViolationException` bewaart een `Set`, dus de
        // volgorde ligt niet vast en een assertie daarop zou willekeurig omvallen.
        val detail = (uitkomst.entity as Problem).detail

        assertTrue(detail.contains("page: moet ten minste 0 zijn"), detail)
        assertTrue(detail.contains("pageSize: moet ten hoogste 100 zijn"), detail)
        assertTrue(detail.contains("; "), "verwacht twee schendingen gescheiden door '; ', was: $detail")
    }

    /**
     * Een aanroeper die honderden ongeldige velden stuurt, mag geen even grote response terugkrijgen.
     * Zowel het aantal schendingen als de totale lengte is begrensd; zonder deze test is die
     * begrenzing weg te refactoren zonder dat iets rood wordt.
     */
    @Test
    fun `heel veel schendingen leveren een begrensd antwoord op`() {
        val veel = (1..500).map { "veld$it" to "melding die een beetje lengte heeft nummer $it" }

        val detail = (ConstraintViolationExceptionMapper().toResponse(schendingen(*veel.toTypedArray())).entity as Problem).detail

        assertTrue(detail.length <= MAX_DETAIL, "detail was ${detail.length} tekens")

        // Op het aantal en niet op een specifiek veld: `ConstraintViolationException` bewaart de
        // schendingen in een `Set`, dus wélke er overblijven ligt niet vast. Een assertie dat juist
        // `veld500` wegviel is daarmee een muntworp die af en toe rood wordt zonder dat er iets stuk
        // is. Twee grenzen werken hier samen — hooguit vijftig schendingen worden verwerkt en het
        // detail wordt op tekens afgekapt — en die tweede is bindend: er past maar een handvol in.
        val teruggekomen = detail.split("; ").size

        assertTrue(teruggekomen <= 20, "er kwamen $teruggekomen schendingen terug van de 500")
    }

    @Test
    fun `zonder schendingen blijft detail weg in plaats van leeg`() {
        assertNull((ConstraintViolationExceptionMapper().toResponse(schendingen()).entity as Problem).detail)
    }

    @ParameterizedTest
    @ValueSource(strings = ["BSN:99999365", "BSN:99999365x", "BSN:999993654"])
    fun `de log noemt pad en aantal van een schending, nooit de waarde of de melding`(waarde: String) {
        val schending = VasteSchending("xOntvanger", "waarde '$waarde' past niet", waarde)

        val (problem, log) = Logvanger().use { logvanger ->
            (ConstraintViolationExceptionMapper().toResponse(ConstraintViolationException(setOf(schending))).entity as Problem) to
                logvanger.tekst()
        }

        assertTrue(log.contains("1 schending(en)"), log)
        assertTrue(log.contains("schendingen=xOntvanger (onbekend)"), log)
        assertTrue(log.contains(problem.instance!!.removePrefix("urn:uuid:")), log)
        herkenbareDelen(waarde.removePrefix("BSN:")).forEach { deel -> assertFalse(log.contains(deel), "'$deel' in de log: $log") }
    }

    @Test
    fun `een segment dat op invoer lijkt, komt als vraagteken in de log`() {
        val log = Logvanger().use { logvanger ->
            ConstraintViolationExceptionMapper().toResponse(schendingen("999993653" to "ongeldig"))
            logvanger.tekst()
        }

        assertTrue(log.contains("schendingen=? (onbekend)"), log)
        assertFalse(log.contains("99999"), log)
    }

    /** Ook een sleutel die op een veldnaam lijkt, zoals een naam: een map-sleutel is altijd invoer. */
    @ParameterizedTest
    @ValueSource(strings = ["999993653", "JanJansen"])
    fun `de sleutel van een element in een map komt als vraagteken in de log`(sleutel: String) {
        val schending = VasteSchending("waarde", "ongeldig", sleutelInMap = sleutel)

        val log = Logvanger().use { logvanger ->
            ConstraintViolationExceptionMapper().toResponse(ConstraintViolationException(setOf(schending)))
            logvanger.tekst()
        }

        assertTrue(log.contains("schendingen=?.waarde (onbekend)"), log)
        assertFalse(log.contains(sleutel), log)
    }

    private fun schendingen(vararg velden: Pair<String, String>): ConstraintViolationException =
        ConstraintViolationException(velden.map { (naam, melding) -> VasteSchending(naam, melding) }.toSet())

    /**
     * Een minimale [ConstraintViolation]: `propertyPath` en `message` voor het antwoord, en een
     * [ongeldig]e waarde die ook in `toString` staat, zoals een eigen melding met
     * `${validatedValue}` haar zou noemen. Met een mock zou dit twintig `every {}`-regels kosten.
     */
    private class VasteSchending(
        private val naam: String,
        private val melding: String,
        private val ongeldig: Any? = null,
        private val sleutelInMap: Any? = null,
    ) : ConstraintViolation<Any> {
        override fun toString(): String = "ConstraintViolationImpl{interpolatedMessage='$melding', propertyPath=$naam, invalidValue=$ongeldig}"
        override fun getMessage(): String = melding
        override fun getPropertyPath(): Path = VastPad(naam, sleutelInMap)
        override fun getMessageTemplate(): String = melding
        override fun getRootBean(): Any? = null
        override fun getRootBeanClass(): Class<Any>? = null
        override fun getLeafBean(): Any? = null
        override fun getExecutableParameters(): Array<Any>? = null
        override fun getExecutableReturnValue(): Any? = null
        override fun getInvalidValue(): Any? = ongeldig
        override fun getConstraintDescriptor(): jakarta.validation.metadata.ConstraintDescriptor<*>? = null
        override fun <U : Any?> unwrap(type: Class<U>?): U = throw UnsupportedOperationException()
    }

    private class VastPad(private val naam: String, private val sleutel: Any?) : Path {
        override fun iterator(): MutableIterator<Path.Node> = mutableListOf<Path.Node>(VasteNode(naam, sleutel)).iterator()
        override fun toString(): String = if (sleutel == null) naam else "[$sleutel].$naam"
    }

    /** Met een [sleutel]: een element in een map, zoals Hibernate Validator het aanlevert. */
    private class VasteNode(private val naam: String, private val sleutel: Any?) : Path.Node {
        override fun getName(): String = naam
        override fun isInIterable(): Boolean = sleutel != null
        override fun getIndex(): Int? = null
        override fun getKey(): Any? = sleutel
        override fun getKind(): jakarta.validation.ElementKind = jakarta.validation.ElementKind.PARAMETER
        override fun <T : Path.Node?> `as`(nodeType: Class<T>?): T = throw UnsupportedOperationException()
    }

    private companion object {
        const val PROBLEM_JSON = "application/problem+json"
        const val MAX_DETAIL = 500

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
