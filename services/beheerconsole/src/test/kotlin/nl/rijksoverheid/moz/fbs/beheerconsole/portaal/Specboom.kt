package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import com.atlassian.oai.validator.OpenApiInteractionValidator
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import io.restassured.RestAssured.given
import nl.rijksoverheid.moz.fbs.beheerconsole.specificatie.Portaalspec

/** De spec als boom, met wat de portaaltests erover willen weten. */
data class Specboom(private val boom: JsonNode) {

    val paden: Set<String> get() = boom.path("paths").fieldNames().asSequence().toSet()

    val tags: Set<String> get() = boom.path("tags").map { it.path("name").asText() }.toSet()

    /**
     * Deze spec zonder wat bij een ander portaal hoort: de gemarkeerde tags met hun operaties, en de
     * gemarkeerde componenten. Op de JSON-boom en los van `Portaalspec`, zodat een fout daar opvalt.
     */
    fun voor(portaal: String): Specboom {
        val kopie = boom.deepCopy<ObjectNode>()
        val vreemd = { knoop: JsonNode -> knoop.path(Portaalspec.EXTENSIE).asText(portaal) != portaal }
        val vreemdeTags = kopie["tags"].filter(vreemd).map { it["name"].asText() }.toSet()

        (kopie["tags"] as ArrayNode).removeIf(vreemd)

        kopie["paths"].forEach { pad ->
            (pad as ObjectNode).removeIf { operatie -> operatie.path("tags").any { it.asText() in vreemdeTags } }
        }

        (kopie["paths"] as ObjectNode).removeIf { it.isEmpty }
        kopie["components"].forEach { (it as ObjectNode).removeIf(vreemd) }

        return Specboom(kopie)
    }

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

    /** Elke `x-beheerportaal` in het document, als JSON-pointer naar het element dat hem draagt. */
    val markeringen: Map<String, JsonNode>
        get() = buildMap { verzamel(boom, "", this) }

    private fun verzamel(knoop: JsonNode, pad: String, uit: MutableMap<String, JsonNode>) {
        knoop.properties().forEach { (naam, waarde) ->
            val hier = "$pad/${naam.replace("~", "~0").replace("/", "~1")}"

            if (naam == Portaalspec.EXTENSIE) uit[pad] = waarde else verzamel(waarde, hier, uit)
        }

        if (knoop.isArray) knoop.forEachIndexed { i, kind -> verzamel(kind, "$pad/$i", uit) }
    }

    private fun verwijzingen(knoop: JsonNode): List<String> =
        knoop.findValues("\$ref").map { it.asText().removePrefix("#/components/") }

    /**
     * Leest het document zoals een afnemer; faalt op een ontbrekend schema of een document dat geen
     * OpenAPI is. Een ontbrekende response of header laat de validator door: die vangt [ontbrekend].
     */
    fun valideer() {
        OpenApiInteractionValidator.createForInlineApiSpecification(boom.toString()).build()
    }

    companion object {
        fun geschreven() = Specboom(ObjectMapper(YAMLFactory()).readTree(Specboom::class.java.getResourceAsStream("/openapi/beheerconsole-api.yaml")))

        fun gepubliceerd() = Specboom(ObjectMapper().readTree(given().`when`().get("/openapi.json").then().statusCode(200).extract().asString()))
    }
}
