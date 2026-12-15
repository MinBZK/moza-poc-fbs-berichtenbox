package nl.rijksoverheid.moz.fbs.beheerconsole.specificatie

import io.quarkus.smallrye.openapi.OpenApiFilter
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import org.eclipse.microprofile.config.ConfigProvider
import org.eclipse.microprofile.openapi.OASFilter
import org.eclipse.microprofile.openapi.models.Extensible
import org.eclipse.microprofile.openapi.models.OpenAPI

/**
 * Publiceert alleen het deel van de spec dat bij dit portaal hoort. De spec is één bron voor beide
 * portalen; wat maar bij één portaal hoort, draagt [EXTENSIE] met de naam van dat portaal: een tag
 * (en daarmee elke operatie met die tag), een pad, een operatie, een schema of een response. Een pad
 * dat geen operatie overhoudt, verdwijnt. Wat geen [EXTENSIE] heeft, hoort bij elk portaal.
 *
 * Bij het bouwen, net als de schermen en de resources: zo beschrijft het document precies wat er in
 * deze build zit, en kan een instelling bij het draaien het niet anders maken. Een onbekend portaal,
 * als property of als waarde van [EXTENSIE], laat de build falen in plaats van stil te veel of te
 * weinig weg te laten. Op andere plekken (een parameter, een header, een property van een schema)
 * kijkt het filter niet; `SpecmarkeringenTest` eist dat de spec daar geen [EXTENSIE] heeft.
 */
@OpenApiFilter(stages = [OpenApiFilter.RunStage.BUILD])
class Portaalspec : OASFilter {

    override fun filterOpenAPI(openAPI: OpenAPI) {
        val portaal = ConfigProvider.getConfig().getValue(Portaal.SLEUTEL, String::class.java)

        filter(openAPI, portaal)
    }

    companion object {
        const val EXTENSIE = "x-beheerportaal"

        fun filter(openAPI: OpenAPI, portaal: String) {
            require(portaal in Portaal.ALLE) { "${Portaal.SLEUTEL}='$portaal', verwacht een van ${Portaal.ALLE}" }

            val anders = { element: Extensible<*>, naam: String -> vreemd(element, naam, portaal) }

            val vreemdeTags = openAPI.tags.orEmpty().filter { anders(it, "tag ${it.name}") }.map { it.name }.toSet()

            openAPI.tags = openAPI.tags?.filterNot { it.name in vreemdeTags }

            openAPI.paths?.pathItems?.forEach { (pad, item) ->
                item.operations.forEach { (methode, operatie) ->
                    val vreemdeTag = operatie.tags.orEmpty().any { it in vreemdeTags }

                    if (anders(operatie, "$methode $pad") || vreemdeTag) item.setOperation(methode, null)
                }

                if (anders(item, "pad $pad") || item.operations.isEmpty()) openAPI.paths.removePathItem(pad)
            }

            openAPI.components?.let { componenten ->
                componenten.schemas = componenten.schemas?.filter { (naam, schema) -> !anders(schema, "schema $naam") }
                componenten.responses = componenten.responses?.filter { (naam, response) -> !anders(response, "response $naam") }
            }
        }

        private fun vreemd(element: Extensible<*>, naam: String, portaal: String): Boolean {
            val waarde = element.extensions?.get(EXTENSIE) ?: return false

            require(waarde in Portaal.ALLE) { "$EXTENSIE van $naam is '$waarde', verwacht een van ${Portaal.ALLE}" }

            return waarde != portaal
        }
    }
}
