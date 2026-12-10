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

    @Test
    fun `een te kort eigen token geeft geen toegang`() {
        given().header("Authorization", "Bearer $KORT").`when`().get(meetgegevens).then().statusCode(401)
    }

    class TeKort : QuarkusTestProfile {
        override fun getConfigProfile(): String = "test,dicht"

        override fun getConfigOverrides(): Map<String, String> =
            BeheerpoortZonderTokenTest.Dicht().configOverrides + ("fbs.beheerpoort.extra-token" to KORT)
    }

    companion object {
        /** 31 tekens: net onder de grens. */
        const val KORT = "eigen-prometheus-maar-te-kort-1"

        /** 32 tekens: precies op de grens. */
        const val LANG = "eigen-prometheus-precies-32-tkns"
    }
}

@QuarkusTest
@TestProfile(BeheerpoortEigenTokenLangTest.LangGenoeg::class)
class BeheerpoortEigenTokenLangTest {

    @TestHTTPResource(value = "/metrics", management = true)
    lateinit var meetgegevens: URL

    @Test
    fun `een eigen token van de minimale lengte geeft toegang`() {
        given().header("Authorization", "Bearer ${BeheerpoortEigenTokenTest.LANG}").`when`().get(meetgegevens).then().statusCode(200)
        given().header("Authorization", "Bearer iets").`when`().get(meetgegevens).then().statusCode(401)
    }

    class LangGenoeg : QuarkusTestProfile {
        override fun getConfigProfile(): String = "test,dicht"

        override fun getConfigOverrides(): Map<String, String> =
            BeheerpoortZonderTokenTest.Dicht().configOverrides + ("fbs.beheerpoort.extra-token" to BeheerpoortEigenTokenTest.LANG)
    }
}
