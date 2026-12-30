package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.model.Request
import com.atlassian.oai.validator.model.SimpleResponse
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * Houdt het portaal aan de spec van het magazijn, in de module van dat magazijn: wijzigt die spec, dan
 * faalt hier een test in plaats van dat pas het scherm leeg blijft.
 */
class MagazijncontractTest {

    private val yaml = ObjectMapper(YAMLFactory())

    private val magazijn = yaml.readTree(SPEC_MAGAZIJN.toFile())

    private val portaal = yaml.readTree(Path.of("src/main/resources/openapi/beheerconsole-api.yaml").toFile())

    @ParameterizedTest
    @ValueSource(strings = [Magazijnantwoorden.LEEG, Magazijnantwoorden.EEN, Magazijnantwoorden.MEER])
    fun `de nagebootste aanmeldingen volgen de spec van het magazijn`(antwoord: String) = volgtSpec(NagebootstMagazijn.PAD, antwoord)

    @ParameterizedTest
    @ValueSource(strings = [Magazijnantwoorden.GEEN_MELDINGEN, Magazijnantwoorden.MELDINGEN])
    fun `de nagebootste instellingen volgen de spec van het magazijn`(antwoord: String) =
        volgtSpec(NagebootstMagazijn.INSTELLINGEN, antwoord)

    @ParameterizedTest
    @ValueSource(strings = [Magazijnantwoorden.GEEN_HANDELINGEN, Magazijnantwoorden.HANDELINGEN])
    fun `de nagebootste handelingen volgen de spec van het magazijn`(antwoord: String) =
        volgtSpec(NagebootstMagazijn.HANDELINGEN, antwoord)

    @ParameterizedTest
    @ValueSource(strings = [Magazijnantwoorden.GEEN_AFWIJKINGEN, Magazijnantwoorden.AFWIJKINGEN])
    fun `de nagebootste logboekafwijkingen volgen de spec van het magazijn`(antwoord: String) =
        volgtSpec(NagebootstMagazijn.LOGBOEKAFWIJKINGEN, antwoord)

    @Test
    fun `het portaal en het scherm kennen elke soort logboekafwijking`() {
        val pad = "/components/schemas/Logboekafwijking/properties/soort/enum"
        val namen = magazijn.at(pad).map(JsonNode::textValue) + "ONBEKEND"
        val blok = Files.readString(SCHERM_LOGBOEK).substringAfter("const SOORTEN").substringBefore("\n};")
        val teksten = Regex("""^ {2}([A-Z_]+): \{$""", RegexOption.MULTILINE).findAll(blok).map { it.groupValues[1] }.toList()

        assertEquals(namen, portaal.at(pad).map(JsonNode::textValue))
        assertEquals(namen.sorted(), teksten.sorted())
    }

    @Test
    fun `het nagebootste antwoord op een aanlevering volgt de spec van het magazijn`() {
        val rapport = validator().validateResponse(NagebootstMagazijn.AANLEVERINGEN, Request.Method.POST, respons(Magazijnantwoorden.AANGELEVERD, 201))

        assertFalse(rapport.hasErrors(), rapport.messages.toString())
    }

    @Test
    fun `het nagebootste antwoord op het opnieuw aanbieden volgt de spec van het magazijn`() {
        val rapport = validator().validateResponse(NagebootstMagazijn.OPNIEUW, Request.Method.POST, respons(Magazijnantwoorden.OPNIEUW_AANGEBODEN))

        assertFalse(rapport.hasErrors(), rapport.messages.toString())
    }

    @Test
    fun `het nagebootste antwoord op het afhandelen volgt de spec van het magazijn`() {
        val rapport = validator().validateResponse(NagebootstMagazijn.AFHANDELEN, Request.Method.POST, respons("""{"wasAlAfgehandeld":false}"""))

        assertFalse(rapport.hasErrors(), rapport.messages.toString())
    }

    // Het portaal geeft het verzoek ongewijzigd door, dus de twee schema's horen gelijk te zijn.
    @ParameterizedTest
    @ValueSource(strings = ["AanleveringRequest", "Ontvanger", "Bijlage", "Aanlevering", "OpnieuwAanbiedenRequest", "OpnieuwAangeboden", "AfhandelenRequest", "Afgehandeld"])
    fun `het portaal en het magazijn vragen hetzelfde bij een handeling`(schema: String) {
        val bijMagazijn = magazijn.at("/components/schemas/$schema")
        val bijPortaal = portaal.at("/components/schemas/$schema").deepCopy<ObjectNode>().apply { remove("x-beheerportaal") }

        assertFalse(bijMagazijn.isMissingNode)
        assertEquals(bijMagazijn, bijPortaal)
    }

    // Een nieuwe handeling in het magazijn zonder tekst hier zou op het scherm "onbekend" heten.
    @ParameterizedTest
    @CsvSource("soort,SOORTEN", "uitkomst,UITKOMSTEN")
    fun `het portaal en het scherm kennen elke soort en uitkomst van een handeling`(veld: String, tabel: String) {
        val pad = "/components/schemas/Handeling/properties/$veld/enum"
        val namen = magazijn.at(pad).map(JsonNode::textValue) + "ONBEKEND"
        val blok = Files.readString(SCHERM_HANDELINGEN).substringAfter("const $tabel").substringBefore("\n};")
        val teksten = Regex("""^ {2}([A-Z_]+): "(.+)",$""", RegexOption.MULTILINE).findAll(blok).map { it.groupValues[1] }.toList()

        assertEquals(namen, portaal.at(pad).map(JsonNode::textValue))
        assertEquals(namen.sorted(), teksten.sorted())
    }

    private fun volgtSpec(pad: String, antwoord: String) {
        val rapport = validator().validateResponse(pad, Request.Method.GET, respons(antwoord))

        assertFalse(rapport.hasErrors(), rapport.messages.toString())
    }

    @Test
    fun `het portaal kent elke soort instelling, en het scherm heeft voor elke code een tekst`() {
        val soort = "/components/schemas/Instelling/properties/soort/enum"
        val codes = magazijn.at("/components/schemas/Instelling/properties/code/enum").map(JsonNode::textValue)
        val blok = Files.readString(SCHERM_INSTELLINGEN).substringAfter("const MELDINGEN").substringBefore("\n};")
        val teksten = Regex("""^ {2}([A-Z_]+): \[""", RegexOption.MULTILINE).findAll(blok).map { it.groupValues[1] }.toList()

        assertEquals(magazijn.at(soort), portaal.at(soort))
        assertEquals(codes.sorted(), teksten.sorted())
    }

    @Test
    fun `het portaal kent elke oorzaak van het magazijn`() {
        assertEquals(oorzaken(magazijn) + "ONBEKEND", oorzaken(portaal))
    }

    // Zonder eigen tekst toont het scherm bij een nieuwe oorzaak dat het hem niet kent, terwijl de spec hem noemt.
    @Test
    fun `het scherm heeft voor elke oorzaak een eigen tekst`() {
        val blok = Files.readString(SCHERM).substringAfter("const OORZAKEN").substringBefore("};")
        val teksten = Regex("""^ {2}([A-Z_]+): "(.+)",$""", RegexOption.MULTILINE).findAll(blok)
            .associate { it.groupValues[1] to it.groupValues[2] }

        assertEquals(oorzaken(portaal).toSet(), teksten.keys)
        assertEquals(teksten.size, teksten.values.toSet().size, "twee oorzaken met dezelfde tekst")
    }

    @Test
    fun `de parameters hebben dezelfde grenzen als bij het magazijn`() {
        assertEquals(grenzen(magazijn), grenzen(portaal))
    }

    private fun validator() = OpenApiInteractionValidator.createForInlineApiSpecification(Files.readString(SPEC_MAGAZIJN)).build()

    private fun respons(body: String, status: Int = 200) =
        SimpleResponse.Builder.status(status).withContentType("application/json").withHeader("API-Version", magazijn.at("/info/version").textValue()).withBody(body).build()

    private fun oorzaken(spec: JsonNode): List<String> =
        spec.at("/components/schemas/Aanmelding/properties/oorzaak/enum").map(JsonNode::textValue)

    // Zonder `pattern`: dat staat alleen in het portaal, voor de generator.
    private fun grenzen(spec: JsonNode): Map<String, Map<String, String>> =
        spec.at("/paths/~1aanmeldingen/get/parameters").associate { parameter ->
            parameter["name"].textValue() to
                parameter["schema"].properties().filter { it.key != "pattern" }.associate { it.key to it.value.toString() }
        }.also { check(it.isNotEmpty()) { "geen parameters gevonden" } }

    private companion object {
        val SCHERM_INSTELLINGEN: Path = Path.of("src/main/webui/src/onderdelen/aansluiting/Instellingen.tsx")

        val SCHERM_LOGBOEK: Path = Path.of("src/main/webui/src/onderdelen/logboek/LogboekPagina.tsx")
        val SCHERM_HANDELINGEN: Path = Path.of("src/main/webui/src/onderdelen/handelingen/HandelingenPagina.tsx")

        val SCHERM: Path = Path.of("src/main/webui/src/onderdelen/wachtrij/WachtrijPagina.tsx")

        val SPEC_MAGAZIJN: Path =
            Path.of("../berichtenmagazijn/src/main/resources/beheerportaal/berichtenmagazijn-beheerportaal-api.yaml")
    }
}
