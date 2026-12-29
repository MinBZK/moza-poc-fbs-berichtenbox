package nl.rijksoverheid.moz.fbs.berichtenmagazijn.validatie

import io.micrometer.core.instrument.MeterRegistry
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import jakarta.inject.Inject
import jakarta.ws.rs.ProcessingException
import nl.rijksoverheid.moz.fbs.common.afhankelijkheid.Afhankelijkheidmeting
import nl.rijksoverheid.moz.fbs.common.profiel.PartijRequest
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielAanroep
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceClient
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * De Profiel-service stuurt headers en een begin van het antwoord, en dan niets meer. Tegen een kale socket, omdat
 * WireMock de headers pas verstuurt als het antwoord begint te lopen.
 */
@QuarkusTest
@TestProfile(StilvallendProfielTestProfile::class)
class StilvallendProfielTest {

    @Inject
    @RestClient
    lateinit var client: ProfielServiceClient

    @Inject
    lateinit var registry: MeterRegistry

    @Test
    fun `een antwoord dat stilvalt telt als storing en houdt de enige connection niet bezet`() {
        val vooraf = storingen()
        val verzoeken = StilvallendeProfielservice.verzoeken.get()

        StilvallendeProfielservice.valtStil = true

        assertTimeoutPreemptively(RUIM) {
            assertThrows(ProcessingException::class.java) { haalPartij() }
        }

        assertEquals(vooraf + 1, storingen())
        // Elke extra poging zou weer twee keer de read-timeout duren.
        assertEquals(verzoeken + 1, StilvallendeProfielservice.verzoeken.get())

        StilvallendeProfielservice.valtStil = false

        assertEquals(0, assertTimeoutPreemptively<Int>(RUIM) { haalPartij().voorkeuren.size })
    }

    /** Zo'n antwoord faalt meteen, dus een nieuwe poging kost geen tijd en komt vaak bij een andere instantie uit. */
    @Test
    fun `een antwoord dat in de headers afbreekt wordt opnieuw geprobeerd en telt als één storing`() {
        val vooraf = storingen()
        val verzoeken = StilvallendeProfielservice.verzoeken.get()

        StilvallendeProfielservice.breektAfInHeaders = true

        try {
            assertThrows(ProcessingException::class.java) { haalPartij() }
        } finally {
            StilvallendeProfielservice.breektAfInHeaders = false
        }

        assertEquals(vooraf + 1, storingen())
        assertEquals(verzoeken + 3, StilvallendeProfielservice.verzoeken.get())
    }

    private fun haalPartij() = ProfielAanroep.haalPartij(client, PartijRequest("BSN", "999993653"))

    private fun storingen(): Long = registry.find(Afhankelijkheidmeting.METER)
        .tags("afhankelijkheid", Afhankelijkheidmeting.PROFIELSERVICE, "kant", "dienst", "oorzaak", "netwerkfout")
        .timers()
        .sumOf { it.count() }

    private companion object {
        val RUIM: Duration = Duration.ofSeconds(15)
    }
}

class StilvallendProfielTestProfile : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        "quarkus.arc.exclude-types" to MockProfielServiceClient::class.java.name,
        "quarkus.rest-client.profiel-service.read-timeout" to "2000",
        "quarkus.rest-client.profiel-service.connection-pool-size" to "1",
    )

    // Een algemene testresource geldt voor alle tests: die van de andere Profiel-tests zou hier het adres
    // overschrijven, en deze dat van hen.
    override fun disableGlobalTestResources() = true

    override fun testResources() =
        listOf(QuarkusTestProfile.TestResourceEntry(StilvallendeProfielservice::class.java))
}

class StilvallendeProfielservice : QuarkusTestResourceLifecycleManager {

    private val server = ServerSocket(0, 0, InetAddress.getLoopbackAddress())

    override fun start(): Map<String, String> {
        thread(isDaemon = true) {
            try {
                while (true) {
                    val connection = server.accept()

                    thread(isDaemon = true) { connection.use(::bedien) }
                }
            } catch (_: SocketException) {
                // De test is klaar.
            }
        }

        return mapOf("quarkus.rest-client.profiel-service.url" to "http://${server.inetAddress.hostAddress}:${server.localPort}")
    }

    override fun stop() = server.close()

    private fun bedien(connection: Socket) {
        val invoer = connection.getInputStream()
        val buffer = ByteArray(BUFFER)

        while (true) {
            val gelezen = invoer.read(buffer)

            if (gelezen < 0) return

            // De body kan los van de headers binnenkomen; hij is het laatste stuk van het verzoek.
            if ("identificatieNummer" !in String(buffer, 0, gelezen)) continue

            verzoeken.incrementAndGet()

            if (breektAfInHeaders) return connection.getOutputStream().write(KOP.take(20).toByteArray())

            val body = if (valtStil) ANTWOORD.take(1) else ANTWOORD

            connection.getOutputStream().write((KOP + body).toByteArray())
        }
    }

    companion object {
        @Volatile
        var valtStil = false

        @Volatile
        var breektAfInHeaders = false

        val verzoeken = AtomicInteger()

        private const val BUFFER = 8192

        private const val ANTWOORD = """{"voorkeuren":[]}"""

        private const val KOP = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${ANTWOORD.length}\r\n\r\n"
    }
}
