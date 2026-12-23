package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.atlassian.oai.validator.model.Request
import com.atlassian.oai.validator.model.SimpleResponse
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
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
    fun `de nagebootste antwoorden volgen de spec van het magazijn`(antwoord: String) {
        val rapport = OpenApiInteractionValidator.createForInlineApiSpecification(Files.readString(SPEC_MAGAZIJN)).build()
            .validateResponse("/q/beheerportaal/v1/aanmeldingen", Request.Method.GET, respons(antwoord))

        assertFalse(rapport.hasErrors(), rapport.messages.toString())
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

    private fun respons(body: String) =
        SimpleResponse.Builder.ok().withContentType("application/json").withHeader("API-Version", "0.1.0").withBody(body).build()

    private fun oorzaken(spec: JsonNode): List<String> =
        spec.at("/components/schemas/Aanmelding/properties/oorzaak/enum").map(JsonNode::textValue)

    // Zonder `pattern`: dat staat alleen in het portaal, voor de generator.
    private fun grenzen(spec: JsonNode): Map<String, Map<String, String>> =
        spec.at("/paths/~1aanmeldingen/get/parameters").associate { parameter ->
            parameter["name"].textValue() to
                parameter["schema"].properties().filter { it.key != "pattern" }.associate { it.key to it.value.toString() }
        }.also { check(it.isNotEmpty()) { "geen parameters gevonden" } }

    private companion object {
        val SCHERM: Path = Path.of("src/main/webui/src/onderdelen/wachtrij/WachtrijPagina.tsx")

        val SPEC_MAGAZIJN: Path =
            Path.of("../berichtenmagazijn/src/main/resources/beheerportaal/berichtenmagazijn-beheerportaal-api.yaml")
    }
}
