package nl.rijksoverheid.moz.fbs.beheerconsole.specificatie

import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import org.eclipse.microprofile.openapi.OASFactory
import org.eclipse.microprofile.openapi.models.Extensible
import org.eclipse.microprofile.openapi.models.OpenAPI
import org.eclipse.microprofile.openapi.models.Operation
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class PortaalspecTest {

    private companion object {
        const val EIGEN = Portaal.MAGAZIJN
        const val ANDER = Portaal.STELSEL
    }

    private fun tag(naam: String, portaal: String? = null) = OASFactory.createTag().name(naam).apply {
        if (portaal != null) addExtension(Portaalspec.EXTENSIE, portaal)
    }

    private fun operatie(vararg tags: String): Operation = OASFactory.createOperation().tags(tags.toList())

    private fun spec(vreemdeTags: Int): OpenAPI {
        val vreemd = (1..vreemdeTags).map { "Vreemd$it" }

        return OASFactory.createOpenAPI()
            .tags(listOf(tag("Gedeeld"), tag("Eigen", EIGEN)) + vreemd.map { tag(it, ANDER) })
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

        Portaalspec.filter(openAPI, EIGEN)

        assertEquals(listOf("Gedeeld", "Eigen"), openAPI.tags.map { it.name })
        assertEquals(setOf("/gedeeld", "/eigen", "/zonder-tag"), openAPI.paths.pathItems.keys)
    }

    @Test
    fun `een pad houdt de operaties die blijven`() {
        val openAPI = spec(1).apply {
            paths.addPathItem("/gemengd", OASFactory.createPathItem().GET(operatie("Gedeeld")).POST(operatie("Vreemd1")))
        }

        Portaalspec.filter(openAPI, EIGEN)

        val gemengd = openAPI.paths.getPathItem("/gemengd")

        assertEquals(setOf("GET"), gemengd.operations.keys.map { it.name }.toSet())
    }

    @Test
    fun `een operatie met ook een vreemde tag hoort bij het andere portaal`() {
        val openAPI = spec(1).apply {
            paths.addPathItem("/beide", OASFactory.createPathItem().GET(operatie("Gedeeld", "Vreemd1")))
        }

        Portaalspec.filter(openAPI, EIGEN)

        assertNull(openAPI.paths.getPathItem("/beide"))
    }

    @Test
    fun `schema's en responses van een ander portaal verdwijnen, de rest blijft`() {
        val openAPI = OASFactory.createOpenAPI().components(
            OASFactory.createComponents()
                .addSchema("Gedeeld", OASFactory.createSchema())
                .addSchema("Eigen", OASFactory.createSchema().addExtension(Portaalspec.EXTENSIE, EIGEN))
                .addSchema("Vreemd", OASFactory.createSchema().addExtension(Portaalspec.EXTENSIE, ANDER))
                .addResponse("Gedeeld", OASFactory.createAPIResponse())
                .addResponse("Vreemd", OASFactory.createAPIResponse().addExtension(Portaalspec.EXTENSIE, ANDER)),
        )

        Portaalspec.filter(openAPI, EIGEN)

        assertEquals(setOf("Gedeeld", "Eigen"), openAPI.components.schemas.keys)
        assertEquals(setOf("Gedeeld"), openAPI.components.responses.keys)
    }

    @Test
    fun `een spec zonder tags, paden of componenten blijft leeg`() {
        val openAPI = OASFactory.createOpenAPI()

        assertDoesNotThrow { Portaalspec.filter(openAPI, EIGEN) }
        assertNull(openAPI.tags)
        assertNull(openAPI.components)
    }

    @Test
    fun `een operatie of pad met een markering volgt die markering`() {
        val openAPI = spec(0).apply {
            paths.addPathItem(
                "/gemengd",
                OASFactory.createPathItem()
                    .GET(operatie("Gedeeld"))
                    .POST(operatie("Gedeeld").addExtension(Portaalspec.EXTENSIE, ANDER)),
            )
            paths.addPathItem("/vreemd-pad", OASFactory.createPathItem().GET(operatie("Gedeeld")).addExtension(Portaalspec.EXTENSIE, ANDER))
            paths.addPathItem("/eigen-pad", OASFactory.createPathItem().GET(operatie("Gedeeld")).addExtension(Portaalspec.EXTENSIE, EIGEN))
        }

        Portaalspec.filter(openAPI, EIGEN)

        assertEquals(setOf("GET"), openAPI.paths.getPathItem("/gemengd").operations.keys.map { it.name }.toSet())
        assertNull(openAPI.paths.getPathItem("/vreemd-pad"))
        assertEquals(setOf("GET"), openAPI.paths.getPathItem("/eigen-pad").operations.keys.map { it.name }.toSet())
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "magazjn", "Magazijn"])
    fun `een onbekend portaal laat de build falen`(portaal: String) {
        val fout = assertThrows(IllegalArgumentException::class.java) { Portaalspec.filter(spec(1), portaal) }

        assertEquals("beheerconsole.portaal='$portaal', verwacht een van [stelsel, magazijn]", fout.message)
    }

    @ParameterizedTest
    @ValueSource(strings = ["magazjn", "[stelsel, magazijn]", ""])
    fun `een onbekende markering laat de build falen, met het element erbij`(markering: String) {
        val openAPI = spec(0).apply { components(OASFactory.createComponents().addSchema("Fout", OASFactory.createSchema().addExtension(Portaalspec.EXTENSIE, markering))) }

        val fout = assertThrows(IllegalArgumentException::class.java) { Portaalspec.filter(openAPI, EIGEN) }

        assertEquals("x-beheerportaal van schema Fout is '$markering', verwacht een van [stelsel, magazijn]", fout.message)
    }

    @ParameterizedTest
    @ValueSource(strings = ["tag Fout", "pad /fout", "GET /fout", "schema Fout", "response Fout"])
    fun `een onbekende markering wordt op elke plek die het filter kent gevonden`(element: String) {
        val markeer = { e: Extensible<*> -> e.addExtension(Portaalspec.EXTENSIE, "magazjn") }
        val openAPI = spec(0).components(OASFactory.createComponents())

        when (element) {
            "tag Fout" -> openAPI.addTag(tag("Fout").also { markeer(it) })
            "pad /fout" -> openAPI.paths.addPathItem("/fout", OASFactory.createPathItem().GET(operatie("Gedeeld")).also { markeer(it) })
            "GET /fout" -> openAPI.paths.addPathItem("/fout", OASFactory.createPathItem().GET(operatie("Gedeeld").also { markeer(it) }))
            "schema Fout" -> openAPI.components.addSchema("Fout", OASFactory.createSchema().also { markeer(it) })
            else -> openAPI.components.addResponse("Fout", OASFactory.createAPIResponse().also { markeer(it) })
        }

        val fout = assertThrows(IllegalArgumentException::class.java) { Portaalspec.filter(openAPI, EIGEN) }

        assertEquals("x-beheerportaal van $element is 'magazjn', verwacht een van [stelsel, magazijn]", fout.message)
    }
}
