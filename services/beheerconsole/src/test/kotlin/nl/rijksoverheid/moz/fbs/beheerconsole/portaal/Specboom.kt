package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import io.restassured.RestAssured.given

/** De spec als boom, met wat de portaaltests erover willen weten. */
class Specboom(private val boom: JsonNode) {

    val paden: Set<String> get() = boom.path("paths").fieldNames().asSequence().toSet()

    val tags: Set<String> get() = boom.path("tags").map { it.path("name").asText() }.toSet()

    /** Elk component als `<soort>/<naam>`, zoals in een `$ref` na `#/components/`. */
    val componenten: Set<String>
        get() = boom.path("components").properties().asSequence()
            .flatMap { (soort, leden) -> leden.fieldNames().asSequence().map { "$soort/$it" } }
            .toSet()

    /** Elk component waar vanuit de paden een `$ref`-keten naartoe leidt, ook als het er niet is. */
    private val bereikt: Set<String>
        get() {
            val bereikt = mutableSetOf<String>()
            val open = ArrayDeque(verwijzingen(boom.path("paths")))

            while (open.isNotEmpty()) {
                val naam = open.removeFirst()

                if (bereikt.add(naam)) open.addAll(verwijzingen(boom.path("components").at("/$naam")))
            }

            return bereikt
        }

    /**
     * De componenten waar vanuit de paden geen `$ref`-keten naartoe leidt. In de geschreven spec
     * zijn dat de schema's die alleen documenteren (de webhook op de beheerpoort); komt er in een
     * portaal iets bij, dan is een component van het andere portaal niet gemarkeerd.
     */
    val onbereikbaar: Set<String> get() = componenten - bereikt

    /** Elke `$ref` die naar een component wijst dat er niet is: dan is een gedeeld component gemarkeerd. */
    val ontbrekend: Set<String> get() = verwijzingen(boom).toSet() - componenten

    private fun verwijzingen(knoop: JsonNode): List<String> =
        knoop.findValues("\$ref").map { it.asText().removePrefix("#/components/") }

    /** Het document zoals een afnemer het leest; faalt op een `$ref` die niet op te lossen is. */
    fun valideer() {
        OpenApiInteractionValidator.createForInlineApiSpecification(boom.toString()).build()
    }

    companion object {
        fun geschreven() = Specboom(ObjectMapper(YAMLFactory()).readTree(Specboom::class.java.getResourceAsStream("/openapi/beheerconsole-api.yaml")))

        fun gepubliceerd() = Specboom(ObjectMapper().readTree(given().`when`().get("/openapi.json").then().statusCode(200).extract().asString()))
    }
}
