package nl.rijksoverheid.moz.fbs.beheerconsole.specificatie

import org.eclipse.microprofile.openapi.OASFactory
import org.eclipse.microprofile.openapi.models.OpenAPI
import org.eclipse.microprofile.openapi.models.Operation
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class PortaalspecTest {

    private fun tag(naam: String, portaal: String? = null) = OASFactory.createTag().name(naam).apply {
        if (portaal != null) addExtension(Portaalspec.EXTENSIE, portaal)
    }

    private fun operatie(vararg tags: String): Operation = OASFactory.createOperation().tags(tags.toList())

    private fun spec(vreemdeTags: Int): OpenAPI {
        val vreemd = (1..vreemdeTags).map { "Vreemd$it" }

        return OASFactory.createOpenAPI()
            .tags(listOf(tag("Gedeeld"), tag("Eigen", "eigen")) + vreemd.map { tag(it, "ander") })
            .paths(
                OASFactory.createPaths()
                    .addPathItem("/gedeeld", OASFactory.createPathItem().GET(operatie("Gedeeld")))
                    .addPathItem("/eigen", OASFactory.createPathItem().GET(operatie("Eigen")))
                    .addPathItem("/zonder-tag", OASFactory.createPathItem().GET(operatie()))
                    .apply { vreemd.forEach { addPathItem("/${it.lowercase()}", OASFactory.createPathItem().GET(operatie(it))) } },
            )
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 2])
    fun `alleen wat bij een ander portaal hoort, verdwijnt`(vreemdeTags: Int) {
        val openAPI = spec(vreemdeTags)

        Portaalspec.filter(openAPI, "eigen")

        assertEquals(listOf("Gedeeld", "Eigen"), openAPI.tags.map { it.name })
        assertEquals(setOf("/gedeeld", "/eigen", "/zonder-tag"), openAPI.paths.pathItems.keys)
    }

    @Test
    fun `een pad houdt de operaties die blijven`() {
        val openAPI = spec(1).apply {
            paths.addPathItem("/gemengd", OASFactory.createPathItem().GET(operatie("Gedeeld")).POST(operatie("Vreemd1")))
        }

        Portaalspec.filter(openAPI, "eigen")

        val gemengd = openAPI.paths.getPathItem("/gemengd")

        assertEquals(setOf("GET"), gemengd.operations.keys.map { it.name }.toSet())
    }

    @Test
    fun `een operatie met ook een vreemde tag hoort bij het andere portaal`() {
        val openAPI = spec(1).apply {
            paths.addPathItem("/beide", OASFactory.createPathItem().GET(operatie("Gedeeld", "Vreemd1")))
        }

        Portaalspec.filter(openAPI, "eigen")

        assertNull(openAPI.paths.getPathItem("/beide"))
    }

    @Test
    fun `schema's en responses van een ander portaal verdwijnen, de rest blijft`() {
        val openAPI = OASFactory.createOpenAPI().components(
            OASFactory.createComponents()
                .addSchema("Gedeeld", OASFactory.createSchema())
                .addSchema("Eigen", OASFactory.createSchema().addExtension(Portaalspec.EXTENSIE, "eigen"))
                .addSchema("Vreemd", OASFactory.createSchema().addExtension(Portaalspec.EXTENSIE, "ander"))
                .addResponse("Gedeeld", OASFactory.createAPIResponse())
                .addResponse("Vreemd", OASFactory.createAPIResponse().addExtension(Portaalspec.EXTENSIE, "ander")),
        )

        Portaalspec.filter(openAPI, "eigen")

        assertEquals(setOf("Gedeeld", "Eigen"), openAPI.components.schemas.keys)
        assertEquals(setOf("Gedeeld"), openAPI.components.responses.keys)
    }

    @Test
    fun `een spec zonder tags, paden of componenten blijft leeg`() {
        val openAPI = OASFactory.createOpenAPI()

        assertDoesNotThrow { Portaalspec.filter(openAPI, "eigen") }
        assertNull(openAPI.tags)
        assertNull(openAPI.components)
    }
}
