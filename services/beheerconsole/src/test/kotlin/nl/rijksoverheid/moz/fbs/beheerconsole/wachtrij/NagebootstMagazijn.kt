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

        const val OPNIEUW = "$PAD/_heraanbieden"

        const val INSTELLINGEN = "/q/beheerportaal/v1/instellingen"

        const val HANDELINGEN = "/q/beheerportaal/v1/handelingen"

        const val LOGBOEKAFWIJKINGEN = "/q/beheerportaal/v1/logboekafwijkingen"

        const val AFHANDELEN = "$LOGBOEKAFWIJKINGEN/_afhandelen"

        const val AANLEVERINGEN = "/q/beheerportaal/v1/aanleveringen"
    }
}

class WachtrijProfiel : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        Portaal.SLEUTEL to Portaal.MAGAZIJN,
        "beheerconsole.magazijn.beheerportaal-token" to TOKEN,
        // Ruim genoeg voor het eerste, koude verzoek op een drukke machine.
        "quarkus.rest-client.magazijn-beheerpoort.read-timeout" to "3000",
        "quarkus.rest-client.magazijn-aanlevering.read-timeout" to "3000",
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

    const val GEEN_HANDELINGEN = """{"handelingen":[],"page":0,"pageSize":20,"totalElements":0,"totalPages":0}"""

    const val HANDELINGEN = """{"handelingen":[
        {"id":9,"begonnenOp":"2026-12-24T09:02:00Z","beheerder":"6f9c2d1e-0b7a-4a53-9a0e-3a1f5c8e2b44","soort":"BERICHT_AANGELEVERD","betreft":"9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11","uitkomst":"GESLAAGD"},
        {"id":8,"begonnenOp":"2026-12-24T09:01:00Z","beheerder":"6f9c2d1e-0b7a-4a53-9a0e-3a1f5c8e2b44","soort":"BERICHT_AANGELEVERD","uitkomst":"MISLUKT"},
        {"id":7,"begonnenOp":"2026-12-24T09:00:00Z","beheerder":"0c1d2e3f-1111-4222-8333-444455556666","soort":"BERICHT_AANGELEVERD","uitkomst":"BEGONNEN"}
      ],"page":1,"pageSize":3,"totalElements":6,"totalPages":2}"""

    const val GEEN_AFWIJKINGEN = """{"afwijkingen":[],"page":0,"pageSize":20,"totalElements":0,"totalPages":0}"""

    const val AFWIJKINGEN = """{"afwijkingen":[
        {"id":9,"opgetredenOp":"2026-12-24T09:02:00Z","soort":"OPSLAG_ONZEKER","betreft":"aanleveren berichtId=9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11"},
        {"id":8,"opgetredenOp":"2026-12-24T09:01:00Z","soort":"WISSEN_ONTBREEKT","betreft":"wissen berichtId=0c1d2e3f-1111-4222-8333-444455556666","afgehandeldOp":"2026-12-24T10:00:00Z"}
      ],"page":1,"pageSize":2,"totalElements":4,"totalPages":2}"""

    const val AANLEVERING_KAAL =
        """{"ontvanger":{"type":"BSN","waarde":"999993653"},"onderwerp":"Onderwerp","inhoud":"Tekst van het bericht"}"""

    const val AANLEVERING_VOL = """{"ontvanger":{"type":"KVK","waarde":"90000001"},"onderwerp":"Onderwerp","inhoud":"Tekst",
        "publicatietijdstip":"2030-01-02T03:04:05Z","bijlagen":[
        {"naam":"een.pdf","mimeType":"application/pdf","inhoud":"ZWVu"},{"naam":"twee.pdf","mimeType":"application/pdf","inhoud":"dHdlZQ=="}]}"""

    const val AANGELEVERD = """{"berichtId":"9e7f2c34-3b0a-4a4e-8f60-1f0f4f3f1a11","publicatietijdstip":"2026-12-24T09:00:00Z"}"""

    const val OPNIEUW_AANGEBODEN = """{"aantal":12}"""

    const val LEEG = """{"aanmeldingen":[],"bestemmingen":[],"page":0,"pageSize":20,"totalElements":0,"totalPages":0}"""

    const val EEN = """{"aanmeldingen":[
        {"id":7,"doel":"aanmeld","wachtSinds":"2026-12-23T09:00:00Z","pogingen":0,"volgendePoging":"2026-12-23T09:00:00Z"}
      ],"bestemmingen":[{"doel":"aanmeld","aantal":1}],"page":0,"pageSize":20,"totalElements":1,"totalPages":1}"""

    const val MEER = """{"aanmeldingen":[
        {"id":11,"doel":"notificatie","wachtSinds":"2026-12-23T10:00:00+01:00","pogingen":3,"volgendePoging":"2026-12-23T11:00:00Z","oorzaak":"HTTP_FOUT","httpStatus":503},
        {"id":12,"doel":"aanmeld","wachtSinds":"2026-12-23T09:30:00Z","pogingen":1,"volgendePoging":"2026-12-23T11:30:00Z","oorzaak":"TIMEOUT"}
      ],"bestemmingen":[{"doel":"aanmeld","aantal":2},{"doel":"notificatie","aantal":5}],"page":2,"pageSize":2,"totalElements":7,"totalPages":4}"""
}
