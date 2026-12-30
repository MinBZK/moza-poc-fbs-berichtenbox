package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekafwijkingen
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.Logregel
import io.opentelemetry.api.trace.SpanContext
import io.mockk.Called
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.StatusCode
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekContext
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekWriteException
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.ProcessingHandler
import jakarta.persistence.PersistenceException
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtRepository
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.OnleesbareRijException
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Borgt de defensieve `bericht == null`-tak in [PublicatieClaimVerwerker]:
 * CASCADE op `publicatie_deliveries.bericht_id` maakt deze tak onbereikbaar
 * in productie, maar handmatige DB-mutaties of toekomstige soft-delete kunnen
 * hem activeren. Test verifieert dat zo'n claim als terminal `MISLUKT` wordt
 * gemarkeerd (geen retry zonder bron-data) i.p.v. eindeloos opnieuw geclaimd,
 * en dat het eigen span-/logregel-beheer van dit pad klopt.
 *
 * Geen `relaxed = true`: MockK genereert dan via reflectie sample-instanties
 * voor default-returntypes, en raakt onze [Publicatiedoel]-`init`-validatie
 * met willekeurige strings.
 */
class PublicatieClaimVerwerkerMissingBerichtTest {

    private val claimer = mockk<PublicatieClaimer>()
    private val berichten = mockk<BerichtRepository>()
    private val cloudEventBuilder = mockk<CloudEventBuilder>()
    private val downstreamClient = mockk<DownstreamClient>()
    private val config = mockk<PublicatieConfig>()
    private val processingHandler = mockk<ProcessingHandler>()
    private val logregels = listOf(Logregel(SpanContext.getInvalid(), "logregel", null, null))
    private val span = mockk<Span>(relaxed = true)
    private val clock: Clock = Clock.fixed(Instant.parse("2026-05-12T10:00:00Z"), ZoneOffset.UTC)

    private val verwerker = PublicatieClaimVerwerker(
        claimer = claimer,
        berichten = berichten,
        cloudEventBuilder = cloudEventBuilder,
        downstreamClient = downstreamClient,
        config = config,
        processingHandler = processingHandler,
        clock = clock,
        afwijkingen = Logboekafwijkingen(mockk(), Clock.systemUTC()),
    )

    private val claim = PublicatieClaim(
        claimId = 1L,
        berichtId = UUID.randomUUID(),
        doel = Publicatiedoel("aanmeld"),
        pogingen = 0,
    )

    private fun stubOntbrekendBericht() {
        every { claimer.claimNuVerwerkbaar(maxBatch = 1) } returns listOf(claim)
        every { berichten.findByBerichtId(claim.berichtId) } returns null
        every { processingHandler.startSpan(any<String>(), any()) } returns span
        every { config.verwerkingsregisterPubliceren() } returns "https://register.example.com/x"
    }

    @Test
    fun `bericht weg = markeerMislukt zonder volgendePoging (terminal MISLUKT)`() {
        stubOntbrekendBericht()

        // Capture markeerMislukt-args zodat we ze direct kunnen verifiëren —
        // omzeilt MockK's `verify { ... }` reflection-pad op niet-relaxed mock.
        val gevangenFout = AtomicReference<String?>()
        val gevangenVolgendePoging = AtomicReference<Instant?>()
        every {
            claimer.markeerMislukt(
                claimId = claim.claimId,
                fout = any(),
                oorzaak = any(),
                volgendePoging = any(),
                any(),
            )
        } answers {
            gevangenFout.set(arg<String>(1))
            gevangenVolgendePoging.set(arg<Instant?>(3))
        }
        every { processingHandler.addLogboekContextToSpan(any(), any<LogboekContext>(), any()) } returns logregels
        justRun { processingHandler.enforceWriteAcknowledgement(any()) }

        verwerker.verwerkEenClaim()

        assertEquals("Bericht niet gevonden", gevangenFout.get())
        assertNull(gevangenVolgendePoging.get(), "terminal MISLUKT vereist null volgendePoging")
        verify { claimer.markeerMislukt(claim.claimId, any(), Mislukoorzaak.BERICHT_ONTBREEKT, null, any()) }
    }

    @Test
    fun `bericht weg = markeerMislukt vóór de logregel, dan span end, dan enforceWriteAcknowledgement`() {
        stubOntbrekendBericht()
        justRun { claimer.markeerMislukt(any(), any(), any(), any(), any()) }
        every { processingHandler.addLogboekContextToSpan(any(), any<LogboekContext>(), any()) } returns logregels
        justRun { processingHandler.enforceWriteAcknowledgement(any()) }

        verwerker.verwerkEenClaim()

        verifyOrder {
            claimer.markeerMislukt(claim.claimId, any(), any(), null, any())
            processingHandler.addLogboekContextToSpan(span, any<LogboekContext>(), any())
            span.end()
            processingHandler.enforceWriteAcknowledgement(true)
        }
    }

    @Test
    fun `bericht weg = LDV-context krijgt status ERROR`() {
        stubOntbrekendBericht()
        justRun { claimer.markeerMislukt(any(), any(), any(), any(), any()) }
        justRun { processingHandler.enforceWriteAcknowledgement(any()) }

        val ldvContextSlot = slot<LogboekContext>()
        every { processingHandler.addLogboekContextToSpan(span, capture(ldvContextSlot), any()) } returns logregels

        verwerker.verwerkEenClaim()

        assertEquals(StatusCode.ERROR, ldvContextSlot.captured.status)
    }

    @Test
    fun `bericht weg = de acknowledgement draait ook als de logregel-opbouw faalt`() {
        // Zelfde invariant als op het verstrekkingspad: de thread-gebonden recorder moet
        // op elke uitgang geconsumeerd worden, met throwOnFailure=false zodat de
        // propagerende fout niet gemaskeerd wordt.
        stubOntbrekendBericht()
        justRun { claimer.markeerMislukt(any(), any(), any(), any(), any()) }

        every {
            processingHandler.addLogboekContextToSpan(any(), any<LogboekContext>(), any())
        } throws IllegalStateException("ldv stuk")

        justRun { processingHandler.enforceWriteAcknowledgement(any()) }

        assertThrows<IllegalStateException> { verwerker.verwerkEenClaim() }

        verify { span.end() }
        verify { processingHandler.enforceWriteAcknowledgement(false) }
    }

    @Test
    fun `bericht weg = ook een Error wordt niet door een schrijffout gemaskeerd`() {
        stubOntbrekendBericht()
        every { claimer.markeerMislukt(any(), any(), any(), any(), any()) } throws StackOverflowError()
        justRun { processingHandler.enforceWriteAcknowledgement(false) }
        every { processingHandler.enforceWriteAcknowledgement(true) } throws
            LogboekWriteException("logregel niet opgeslagen")

        assertThrows<StackOverflowError> { verwerker.verwerkEenClaim() }

        verify { span.end() }
    }

    @Test
    fun `een onleesbaar bericht of een onleesbare aanmelding wordt definitief mislukt, zonder levering`() {
        stubOntbrekendBericht()
        every { berichten.findByBerichtId(claim.berichtId) } throws
            OnleesbareRijException(claim.berichtId, DomainValidationException("kapot"))
        justRun { claimer.markeerMislukt(any(), any(), any(), any(), any()) }
        justRun { processingHandler.enforceWriteAcknowledgement(any()) }

        val ldvContexten = mutableListOf<LogboekContext>()
        every { processingHandler.addLogboekContextToSpan(span, capture(ldvContexten), any()) } returns logregels

        assertTrue(verwerker.verwerkEenClaim(), "de ronde gaat door met de volgende rij")

        val onleesbaar = OnleesbareClaim(claimId = 2L, berichtId = UUID.randomUUID())
        every { claimer.claimNuVerwerkbaar(maxBatch = 1) } returns listOf(onleesbaar)

        assertTrue(verwerker.verwerkEenClaim(), "de ronde gaat door met de volgende rij")

        verify(exactly = 1) { claimer.markeerMislukt(claim.claimId, any(), Mislukoorzaak.ONLEESBAAR, null, null) }
        verify(exactly = 1) { claimer.markeerMislukt(2L, any(), Mislukoorzaak.ONLEESBAAR, null, null) }
        verify { downstreamClient wasNot Called }
        verify(exactly = 2) { span.setAttribute("publicatie.fout", "gegevens-onleesbaar") }
        verify(exactly = 1) { processingHandler.startSpan("publicatie-aanmeld", any()) }
        verify(exactly = 1) { processingHandler.startSpan("publicatie-_onbekend", any()) }
        assertEquals(listOf(claim.berichtId, onleesbaar.berichtId).map { it.toString() }, ldvContexten.map { it.dataSubjectId })
        assertTrue(ldvContexten.all { it.status == StatusCode.ERROR && it.dataSubjectType == "BERICHT_ID_ONLY" })
    }

    // Een storing gaat over: die rij moet blijven staan voor de volgende ronde.
    @Test
    fun `een databasefout bij het lezen van het bericht markeert niets en draait terug`() {
        stubOntbrekendBericht()
        every { berichten.findByBerichtId(claim.berichtId) } throws PersistenceException("verbinding weg")

        assertThrows<PersistenceException> { verwerker.verwerkEenClaim() }

        verify(exactly = 0) { claimer.markeerMislukt(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `bericht weg = een LDV-schrijffout propageert`() {
        stubOntbrekendBericht()
        justRun { claimer.markeerMislukt(any(), any(), any(), any(), any()) }
        every { processingHandler.addLogboekContextToSpan(any(), any<LogboekContext>(), any()) } returns logregels
        every {
            processingHandler.enforceWriteAcknowledgement(any())
        } throws LogboekWriteException("Logregel kon niet in het Logboek worden opgeslagen")

        assertThrows<LogboekWriteException> { verwerker.verwerkEenClaim() }
    }
}
