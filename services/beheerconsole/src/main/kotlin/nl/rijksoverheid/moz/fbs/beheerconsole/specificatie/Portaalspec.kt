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
 * (en daarmee elk pad met die tag), een schema of een response. Wat geen [EXTENSIE] heeft, hoort bij
 * elk portaal.
 *
 * Bij het bouwen, net als de schermen en de resources: zo beschrijft het document precies wat er in
 * deze build zit, en kan een instelling bij het draaien het niet anders maken.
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
            val vreemd = { element: Extensible<*> -> element.extensions?.get(EXTENSIE)?.let { it != portaal } ?: false }

            val vreemdeTags = openAPI.tags.orEmpty().filter(vreemd).map { it.name }.toSet()

            openAPI.tags = openAPI.tags?.filterNot { it.name in vreemdeTags }

            openAPI.paths?.pathItems?.forEach { (pad, item) ->
                item.operations.forEach { (methode, operatie) ->
                    if (operatie.tags.orEmpty().any { it in vreemdeTags }) item.setOperation(methode, null)
                }

                if (item.operations.isEmpty()) openAPI.paths.removePathItem(pad)
            }

            openAPI.components?.let { componenten ->
                componenten.schemas = componenten.schemas?.filterValues { !vreemd(it) }
                componenten.responses = componenten.responses?.filterValues { !vreemd(it) }
            }
        }
    }
}
