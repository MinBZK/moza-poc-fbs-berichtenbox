package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import io.restassured.RestAssured.given

/** De gebouwde app zoals een browser hem laadt: index.html en elk script dat die noemt. */
object PortaalBundel {
    private val SCRIPT = Regex("src=\"(/assets/[^\"]+\\.js)\"")

    fun lees(): String {
        val index = given().`when`().get("/").then().statusCode(200).extract().asString()
        val scripts = SCRIPT.findAll(index).map { it.groupValues[1] }.toList()

        check(scripts.isNotEmpty()) { "geen script in index.html: $index" }

        return index + scripts.joinToString("") { given().`when`().get(it).then().statusCode(200).extract().asString() }
    }
}
