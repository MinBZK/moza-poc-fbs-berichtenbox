package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import io.restassured.RestAssured.given

/**
 * De gebouwde app zoals een browser hem kan laden: index.html en elk script dat daarin of in een
 * ander script genoemd wordt, ook de stukken die pas later geladen worden (`import("./…js")`).
 * Zonder die stukken zou een scherm dat de app pas later laadt, buiten de bundeltests vallen.
 */
object PortaalBundel {
    class Bundel(val tekst: String, val scripts: Set<String>)

    private val VERWIJZING = Regex("""(?:/assets/|\./)([A-Za-z0-9_.-]+\.js)""")

    fun lees(): Bundel {
        val index = given().`when`().get("/").then().statusCode(200).extract().asString()
        val gelezen = linkedMapOf<String, String>()
        val open = ArrayDeque(scripts(index))

        check(open.isNotEmpty()) { "geen script in index.html: $index" }

        while (open.isNotEmpty()) {
            val naam = open.removeFirst()

            if (naam in gelezen) continue

            val inhoud = given().`when`().get("/assets/$naam").then().statusCode(200).extract().asString()

            gelezen[naam] = inhoud
            open.addAll(scripts(inhoud))
        }

        return Bundel(index + gelezen.values.joinToString(""), gelezen.keys)
    }

    private fun scripts(tekst: String): List<String> = VERWIJZING.findAll(tekst).map { it.groupValues[1] }.toList()
}
