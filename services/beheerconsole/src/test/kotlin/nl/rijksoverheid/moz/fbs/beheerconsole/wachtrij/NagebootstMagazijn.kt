package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import io.quarkus.test.junit.QuarkusTestProfile
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal

/** De beheerpoort van een magazijn over HTTP, zodat de client, zijn time-out en zijn headers echt draaien. */
class NagebootstMagazijn : QuarkusTestResourceLifecycleManager {

    override fun start(): Map<String, String> {
        server.start()

        return mapOf("quarkus.rest-client.magazijn-beheerpoort.url" to server.baseUrl())
    }

    override fun stop() = server.stop()

    companion object {
        val server = WireMockServer(options().dynamicPort())

        const val PAD = "/q/beheerportaal/v1/aanmeldingen"

        const val INSTELLINGEN = "/q/beheerportaal/v1/instellingen"
    }
}

class WachtrijProfiel : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        Portaal.SLEUTEL to Portaal.MAGAZIJN,
        "beheerconsole.magazijn.beheerportaal-token" to TOKEN,
        "quarkus.rest-client.magazijn-beheerpoort.read-timeout" to "500",
    )

    override fun testResources() = listOf(QuarkusTestProfile.TestResourceEntry(NagebootstMagazijn::class.java))

    companion object {
        const val TOKEN = "testtoken-voor-de-beheerportaal-api-0123"
    }
}

/** Antwoorden van het magazijn; `MagazijncontractTest` houdt ze aan de spec van het magazijn. */
object Magazijnantwoorden {

    const val GEEN_MELDINGEN = """{"meldingen":[]}"""

    const val MELDINGEN = """{"meldingen":[
        {"code":"OUTBOUND_TLS_DISABLED","soort":"ONVEILIG","instelling":"FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT"},
        {"code":"BEHEERPOORT_TOKEN_TE_KORT","soort":"ONVOLLEDIG","instelling":"BEHEERPOORT_EXTRA_TOKEN"}
      ]}"""

    const val LEEG = """{"aanmeldingen":[],"page":0,"pageSize":20,"totalElements":0,"totalPages":0}"""

    const val EEN = """{"aanmeldingen":[
        {"id":7,"doel":"aanmeld","wachtSinds":"2026-12-23T09:00:00Z","pogingen":0,"volgendePoging":"2026-12-23T09:00:00Z"}
      ],"page":0,"pageSize":20,"totalElements":1,"totalPages":1}"""

    const val MEER = """{"aanmeldingen":[
        {"id":11,"doel":"notificatie","wachtSinds":"2026-12-23T10:00:00+01:00","pogingen":3,"volgendePoging":"2026-12-23T11:00:00Z","oorzaak":"HTTP_FOUT","httpStatus":503},
        {"id":12,"doel":"aanmeld","wachtSinds":"2026-12-23T09:30:00Z","pogingen":1,"volgendePoging":"2026-12-23T11:30:00Z","oorzaak":"TIMEOUT"}
      ],"page":2,"pageSize":2,"totalElements":7,"totalPages":4}"""
}
