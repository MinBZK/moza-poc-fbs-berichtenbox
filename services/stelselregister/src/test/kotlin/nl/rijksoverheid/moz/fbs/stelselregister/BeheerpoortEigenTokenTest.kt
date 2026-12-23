package nl.rijksoverheid.moz.fbs.stelselregister

import io.quarkus.test.common.http.TestHTTPResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import org.junit.jupiter.api.Test
import java.net.URL

/**
 * Een zelfgekozen token buiten dev/test: te kort geldt het niet (de poort blijft dicht, ook voor dat
 * token), lang genoeg wel. Met het samengestelde profiel `test,dicht`, zoals in
 * [BeheerpoortZonderTokenTest].
 */
@QuarkusTest
@TestProfile(BeheerpoortEigenTokenTest.TeKort::class)
class BeheerpoortEigenTokenTest {

    @TestHTTPResource(value = "/metrics", management = true)
    lateinit var meetgegevens: URL

    // Deze dienst heeft geen beheerportaal-API: een geldig token komt hier voorbij de controle op een 404 uit.
    @TestHTTPResource(value = "/beheerportaal/v1/aanmeldingen", management = true)
    lateinit var beheerportaal: URL

    @Test
    fun `een te kort eigen token geeft geen toegang`() {
        given().header("Authorization", "Bearer $KORT").`when`().get(meetgegevens).then().statusCode(401)
    }

    @Test
    fun `een te kort token voor het beheerportaal geeft geen toegang, ook niet als volgend token`() {
        for (token in listOf(KORT_PORTAAL, KORT_VOLGEND)) {
            given().header("Authorization", "Bearer $token").`when`().get(beheerportaal).then().statusCode(401)
        }
    }

    class TeKort : QuarkusTestProfile {
        override fun getConfigProfile(): String = "test,dicht"

        override fun getConfigOverrides(): Map<String, String> =
            BeheerpoortZonderTokenTest.Dicht().configOverrides + mapOf(
                "fbs.beheerpoort.extra-token" to KORT,
                "fbs.beheerportaal.token" to KORT_PORTAAL,
                "fbs.beheerportaal.token-volgend" to KORT_VOLGEND,
            )
    }

    companion object {
        /** 31 tekens: net onder de grens. */
        const val KORT = "eigen-prometheus-maar-te-kort-1"
        const val KORT_PORTAAL = "beheerportaal-maar-te-kort-0001"
        const val KORT_VOLGEND = "beheerportaal-volgend-te-kort-1"

        /** 32 tekens: precies op de grens. */
        const val LANG = "eigen-prometheus-precies-32-tkns"
        const val LANG_PORTAAL = "beheerportaal-precies-32-tekens1"
    }
}

@QuarkusTest
@TestProfile(BeheerpoortEigenTokenLangTest.LangGenoeg::class)
class BeheerpoortEigenTokenLangTest {

    @TestHTTPResource(value = "/metrics", management = true)
    lateinit var meetgegevens: URL

    // Deze dienst heeft geen beheerportaal-API: een geldig token komt hier voorbij de controle op een 404 uit.
    @TestHTTPResource(value = "/beheerportaal/v1/aanmeldingen", management = true)
    lateinit var beheerportaal: URL

    @Test
    fun `een eigen token van de minimale lengte geeft toegang`() {
        given().header("Authorization", "Bearer ${BeheerpoortEigenTokenTest.LANG}").`when`().get(meetgegevens).then().statusCode(200)
        given().header("Authorization", "Bearer iets").`when`().get(meetgegevens).then().statusCode(401)
    }

    @Test
    fun `een token voor het beheerportaal van de minimale lengte geeft alleen daar toegang`() {
        val token = BeheerpoortEigenTokenTest.LANG_PORTAAL

        given().header("Authorization", "Bearer $token").`when`().get(beheerportaal).then().statusCode(404)
        given().header("Authorization", "Bearer $token").`when`().get(meetgegevens).then().statusCode(401)
        given().header("Authorization", "Bearer ${BeheerpoortEigenTokenTest.LANG}").`when`().get(beheerportaal).then().statusCode(401)
    }

    class LangGenoeg : QuarkusTestProfile {
        override fun getConfigProfile(): String = "test,dicht"

        override fun getConfigOverrides(): Map<String, String> =
            BeheerpoortZonderTokenTest.Dicht().configOverrides + mapOf(
                "fbs.beheerpoort.extra-token" to BeheerpoortEigenTokenTest.LANG,
                "fbs.beheerportaal.token" to BeheerpoortEigenTokenTest.LANG_PORTAAL,
            )
    }
}
