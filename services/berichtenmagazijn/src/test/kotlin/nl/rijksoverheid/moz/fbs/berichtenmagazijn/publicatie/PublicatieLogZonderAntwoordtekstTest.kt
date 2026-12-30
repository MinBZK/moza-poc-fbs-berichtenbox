package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekafwijkingen
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.Span
import jakarta.enterprise.inject.Instance
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekContext
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.Logregel
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.ProcessingHandler
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtRepository
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Optional
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Wat een bestemming terugstuurt, kan een naam of e-mailadres bevatten en hoort niet in de
 * applicatielog; in `laatste_fout` blijft het staan voor onderzoek. Met de echte [DownstreamClient],
 * omdat de tekst ook via een exceptie van de HTTP-client in de log kan komen.
 */
class PublicatieLogZonderAntwoordtekstTest {

    private class Downstream(private val u: String, private val hash: String?) : PublicatieConfig.Downstream {
        override fun url(): String = u
        override fun grantHash(): Optional<String> = Optional.ofNullable(hash)
        override fun maxPogingen(): Int = 3

        override fun backoff(): PublicatieConfig.Backoff = object : PublicatieConfig.Backoff {
            override fun basis(): Duration = Duration.ofSeconds(1)
            override fun plafond(): Duration = Duration.ofHours(1)
        }
    }

    private class JsonFout(melding: String) : JsonProcessingException(melding)

    private val nu = Instant.parse("2026-05-12T10:00:00Z")
    private val claimer = mockk<PublicatieClaimer>()
    private val config = mockk<PublicatieConfig>()
    private val cloudEventBuilder = mockk<CloudEventBuilder>()
    private val bericht = Bericht(
        berichtId = UUID.randomUUID(),
        afzender = Oin("00000001003214345000"),
        ontvanger = Bsn("999993653"),
        onderwerp = "X",
        inhoud = "x",
        tijdstipOntvangst = nu,
        publicatietijdstip = nu,
    )
    private val event = CloudEvent(
        id = "id-1", source = "src", specversion = "1.0", type = "t",
        subject = bericht.berichtId.toString(), time = nu,
        datacontenttype = "application/json",
        dataschema = "https://example/schema",
        data = BerichtData(
            berichtId = bericht.berichtId, afzender = bericht.afzender.waarde,
            ontvanger = OntvangerData("BSN", bericht.ontvanger.waarde),
            onderwerp = "X",
            tijdstipOntvangst = nu,
            publicatietijdstip = nu,
        ),
    )

    @ParameterizedTest(name = "HTTP {0}: {1}")
    @CsvSource("400,definitief mislukt", "503,retry gepland")
    fun `een foutantwoord staat met status in de log, en met tekst alleen in de outbox`(status: Int, regel: String) {
        val uitkomst = DownstreamHttpServer().use { server ->
            server.statusVoorAanroep = { _ -> status }
            server.antwoordBody = "ontvanger $NAAM ($MAIL) onbekend"
            server.start()

            publiceer(server.baseUrl, hash = "hash")
        }

        assertZonderPersoonsgegevens(uitkomst.log)
        assertTrue(uitkomst.log.contains(regel), uitkomst.log)
        assertTrue(uitkomst.log.contains("berichtId=${bericht.berichtId}"), uitkomst.log)
        assertTrue(uitkomst.log.contains("reden=HTTP $status van aanmeld (Fsc-Transaction-Id="), uitkomst.log)
        assertTrue(uitkomst.laatsteFout.contains(NAAM), uitkomst.laatsteFout)
    }

    // De HTTP-client van de JDK citeert de onleesbare regel in de melding van zijn exceptie.
    @ParameterizedTest
    @ValueSource(strings = ["$NAAM $MAIL\r\n\r\n", "HTTP/1.1 abc $NAAM\r\n\r\n", "HTTP/1.1 200 OK\r\nContent-Length: $NAAM\r\n\r\n"])
    fun `een antwoord dat de HTTP-client niet kan lezen, staat alleen in de outbox`(antwoord: String) {
        val uitkomst = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { socket ->
            thread(isDaemon = true) {
                socket.accept().use { connection ->
                    connection.getInputStream().read(ByteArray(BUFFER))
                    connection.getOutputStream().write(antwoord.toByteArray())
                    connection.getOutputStream().flush()
                    connection.shutdownOutput()
                    connection.getInputStream().readAllBytes()
                }
            }

            publiceer("http://127.0.0.1:${socket.localPort}/events")
        }

        assertZonderPersoonsgegevens(uitkomst.log)
        assertTrue(uitkomst.log.contains("categorie=NetwerkFout"), uitkomst.log)
        assertTrue(uitkomst.log.contains("Exception naar aanmeld"), uitkomst.log)
        assertTrue(uitkomst.laatsteFout.contains(NAAM), uitkomst.laatsteFout)
    }

    // Een fout in de eigen instellingen bevat geen tekst van de bestemming en moet in de log te vinden zijn.
    @Test
    fun `een configuratiefout staat met zijn reden in de log`() {
        val uitkomst = publiceer("http://magazijn.example/events")

        assertTrue(uitkomst.log.contains("reden=Plain http:// alleen toegestaan voor loopback"), uitkomst.log)
    }

    // Jackson citeert een stuk van de waarde die niet te schrijven was: hier het bericht zelf.
    @Test
    fun `een bericht dat niet te serialiseren is, staat niet in de log`() {
        val mapper = mockk<ObjectMapper>()
        every { mapper.writeValueAsBytes(any()) } throws JsonFout("onderwerp voor $NAAM")

        val uitkomst = publiceer("http://localhost:1/events", mapper = mapper)

        assertZonderPersoonsgegevens(uitkomst.log)
        assertTrue(uitkomst.log.contains("Serialisatie van CloudEvent mislukt"), uitkomst.log)
        assertTrue(uitkomst.log.contains(JsonFout::class.java.name), uitkomst.log)
    }

    @Test
    fun `een event dat niet op te bouwen is, staat niet in de log`() {
        val uitkomst = publiceer("http://localhost:1/events") {
            every { cloudEventBuilder.bouw(bericht, any(), any()) } throws IllegalStateException("onderwerp voor $NAAM")
        }

        assertZonderPersoonsgegevens(uitkomst.log)
        assertTrue(uitkomst.log.contains("CloudEvent niet op te bouwen: berichtId=${bericht.berichtId}"), uitkomst.log)
        assertTrue(uitkomst.log.contains("IllegalStateException"), uitkomst.log)
    }

    private class Uitkomst(val log: String, val laatsteFout: String)

    private fun publiceer(
        url: String,
        hash: String? = null,
        mapper: ObjectMapper = ObjectMapper().registerModule(JavaTimeModule()),
        stel: () -> Unit = {},
    ): Uitkomst {
        val doel = Publicatiedoel("aanmeld")
        val laatsteFout = slot<String>()
        every { claimer.claimNuVerwerkbaar(maxBatch = 1) } returns listOf(PublicatieClaim(7L, bericht.berichtId, doel, 0))
        justRun { claimer.markeerMislukt(7L, capture(laatsteFout), any(), any(), any()) }
        every { cloudEventBuilder.bouw(bericht, doel, any()) } returns event
        every { config.downstreams() } returns mapOf(doel.key to Downstream(url, hash))
        every { config.verwerkingsregisterPubliceren() } returns "https://register.example.com/x"

        every { config.client() } returns mockk {
            every { connectTimeout() } returns Duration.ofSeconds(5)
            every { requestTimeout() } returns Duration.ofSeconds(10)
        }

        every { config.outway() } returns object : PublicatieConfig.Outway {
            override fun host(): Optional<String> = Optional.of("127.0.0.1")
        }

        stel()

        val berichten = mockk<BerichtRepository> { every { findByBerichtId(bericht.berichtId) } returns bericht }

        val handler = mockk<ProcessingHandler> {
            every { startSpan(any<String>(), any()) } returns mockk<Span>(relaxed = true)
            every { addLogboekContextToSpan(any(), any<LogboekContext>(), any()) } returns emptyList<Logregel>()
            justRun { enforceWriteAcknowledgement(any()) }
        }

        val openTelemetry = mockk<Instance<OpenTelemetry>> { every { isResolvable } returns false }
        val client = DownstreamClient(config, mapper, openTelemetry, "prod", SimpleMeterRegistry())
        val verwerker = PublicatieClaimVerwerker(
            claimer, berichten, cloudEventBuilder, client, config, handler, Clock.fixed(nu, ZoneOffset.UTC),
            Logboekafwijkingen(mockk(), Clock.systemUTC()),
        )

        val log = Logvanger().use { vanger ->
            verwerker.verwerkEenClaim()
            client.stop()
            vanger.tekst()
        }

        verify(exactly = 1) { claimer.markeerMislukt(7L, any(), any(), any(), any()) }

        return Uitkomst(log, laatsteFout.captured)
    }

    private fun assertZonderPersoonsgegevens(log: String) {
        listOf(NAAM, MAIL, bericht.ontvanger.waarde).forEach { assertFalse(log.contains(it), "'$it' staat in de log: $log") }
    }

    private companion object {
        const val NAAM = "Jan-de-Vries"
        const val MAIL = "jan@voorbeeld.example"
        const val BUFFER = 65_536
    }
}
