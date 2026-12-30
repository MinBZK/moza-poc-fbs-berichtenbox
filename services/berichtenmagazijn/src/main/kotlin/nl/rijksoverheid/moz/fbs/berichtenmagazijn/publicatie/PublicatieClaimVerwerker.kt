package nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie

import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.context.Context
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import nl.mijnoverheidzakelijk.ldv.exporter.LogboekWriteFailureRecorder
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekContext
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.Logregel
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.ProcessingHandler
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekafwijkingen
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.MislukteUitkomst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.BerichtRepository
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.OnleesbareRijException
import nl.rijksoverheid.moz.fbs.common.FoutBeschrijving
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import java.time.Clock
import java.time.Instant

/**
 * Verwerkt één geclaimde delivery binnen een eigen transactie (`REQUIRES_NEW`).
 *
 * **Aparte bean, geen private methode in [PublicatieStream]:** `@Transactional` werkt
 * alleen via de CDI-proxy; een in-class call zou de interceptor overslaan.
 *
 * **`REQUIRES_NEW` per claim, niet per batch:** een trage downstream (HTTP-timeout 10s ×
 * batch 50) zou een batch-transactie voorbij `idle_in_transaction_session_timeout` open
 * houden → Postgres kapt af → status-updates weg → duplicate sends. Per-claim houdt het
 * lock kort en isoleert fouten tussen claims.
 *
 * **At-least-once, geen exactly-once:** crasht het tussen de 2xx en de commit van
 * `markeerGeslaagd`, dan wordt de claim opnieuw verzonden. Downstream-idempotency op
 * `(source, id)` is daarom verplicht; [CloudEventBuilder] geeft een deterministische id.
 */
// Elke parameter is een eigen stap in het verwerken van een claim; groeperen geeft alleen een extra laag.
@Suppress("LongParameterList")
@ApplicationScoped
class PublicatieClaimVerwerker(
    private val claimer: PublicatieClaimer,
    private val berichten: BerichtRepository,
    private val cloudEventBuilder: CloudEventBuilder,
    private val downstreamClient: DownstreamClient,
    private val config: PublicatieConfig,
    private val processingHandler: ProcessingHandler,
    private val clock: Clock,
    private val afwijkingen: Logboekafwijkingen,
) {

    private val log = Logger.getLogger(PublicatieClaimVerwerker::class.java)
    private val mislukteUitkomst = MislukteUitkomst(processingHandler, afwijkingen)

    /**
     * Cache van per-doel gestripte downstream-URLs. URLs zijn config-stabiel (SmallRye
     * rebindt niet at runtime), dus éénmaal parsen per (doel, url) bespaart elke claim
     * een URI-roundtrip. `ConcurrentHashMap` wegens parallelle scheduler-/CDI-toegang;
     * cardinaliteit ≤ aantal downstreams (2–5).
     */
    private val gestripteDownstreamUrls = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * Begrenst de "doel niet meer in config"-warn tot 1× per [ONBEKEND_DOEL_WARN_COOLDOWN]
     * per [Publicatiedoel] — anders een log-storm tijdens config-removal. Sleutel is het
     * value-class (niet de rauwe string) zodat een refactor geen vreemde identifier doorgeeft.
     */
    private val onbekendDoelWarnLimiter = LogStormLimiter<Publicatiedoel>(
        cooldown = ONBEKEND_DOEL_WARN_COOLDOWN,
        clock = clock,
    )

    /**
     * Claimt één rij + verwerkt + markeert in één transactie. Retourneert
     * `true` als er een claim verwerkt is, `false` als er geen openstaand
     * werk meer is. [PublicatieStream] loopt hierop tot er niets meer is
     * of de batch-grens bereikt is.
     */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    fun verwerkEenClaim(): Boolean {
        val claim = claimer.claimNuVerwerkbaar(maxBatch = 1).firstOrNull() ?: return false

        try {
            when (claim) {
                is PublicatieClaim -> verwerkClaim(claim)
                is OnleesbareClaim -> verwerkZonderVerstrekking(claim, DownstreamClient.ONBEKEND_DOEL, NietTePubliceren.ONLEESBAAR)
            }
        } catch (ex: RuntimeException) {
            // De poller logt de fout zelf, zonder melding; zonder deze regel is de rij niet te vinden.
            log.errorf(
                "Claim niet verwerkt, wordt teruggedraaid: claimId=%d berichtId=%s doel=%s",
                claim.claimId, claim.berichtId, (claim as? PublicatieClaim)?.doel ?: DownstreamClient.ONBEKEND_DOEL,
            )
            throw ex
        }

        return true
    }

    /**
     * De logregel gaat eruit vóór de levering. Faalt het schrijven, dan gooit
     * [ProcessingHandler.enforceWriteAcknowledgement], rolt deze `REQUIRES_NEW`-transactie
     * en blijft de claim openstaan — er is dan niets geleverd, dus de retry is veilig.
     * Andersom zou een rollback ná een geslaagde levering een dubbele levering opleveren.
     *
     * De logregel legt daarmee de voorgenomen verstrekking vast, niet de uitkomst: de
     * LDV-schrijfactie loopt over een eigen JDBC-verbinding met een eigen commit, dus een
     * rollback haalt hem niet meer weg. Staat vast dat de afnemer het bericht niet kreeg,
     * dan krijgt de logregel een ERROR-child via [MislukteUitkomst]. Bij een onzekere
     * levering niet: liever een verstrekking te veel in het logboek dan een te weinig.
     */
    private fun verwerkClaim(claim: PublicatieClaim) {
        val bericht = try {
            berichten.findByBerichtId(claim.berichtId)
        } catch (_: OnleesbareRijException) {
            // De hydratatie heeft de oorzaak al gelogd. Doorgooien zou de claim terugdraaien, en dan
            // houdt deze rij elke ronde alles achter zich tegen.
            verwerkZonderVerstrekking(claim, claim.doel.key, NietTePubliceren.ONLEESBAAR)
            return
        }

        if (bericht == null) {
            verwerkZonderVerstrekking(claim, claim.doel.key, NietTePubliceren.ONTBREEKT)
            return
        }

        val downstreamConfig = config.downstreams()[claim.doel.key]

        val logregels = legVerstrekkingVast(claim, bericht, downstreamConfig)
        val kenmerken = "publiceren berichtId=${claim.berichtId} doel=${claim.doel} claimId=${claim.claimId}"
        val nu = clock.instant()

        // Een opbouwfout herhaalt zich bij elke poging. Als SerialisatieFout wordt de claim
        // terminaal; opnieuw gooien zou de transactie terugdraaien en elke pollronde een
        // nieuwe logregel met ERROR-child opleveren.
        //
        // Error apart: die valt ook vóór de levering en verdient zijn uitkomst, maar hoort door te gaan.
        val event = try {
            cloudEventBuilder.bouw(bericht, claim.doel, nu)
        } catch (ex: Exception) {
            log.errorf(Foutspoor.van(ex), "CloudEvent niet op te bouwen: berichtId=%s doel=%s", claim.berichtId, claim.doel)
            null
        } catch (ex: Error) {
            mislukteUitkomst.legZekereFoutVast(logregels, ex, kenmerken)
            throw ex
        }

        val resultaat = event?.let { downstreamClient.lever(claim.doel, it) }
            ?: DownstreamResultaat.SerialisatieFout.voorVerzending("CloudEvent niet op te bouwen")

        when (resultaat) {
            is DownstreamResultaat.Geslaagd -> verwerkGeslaagd(claim, nu)
            is DownstreamResultaat.Mislukt -> {
                mislukteUitkomst.legLeveringVast(logregels, resultaat, kenmerken)
                verwerkMislukt(claim, resultaat, nu, downstreamConfig)
            }
        }
    }

    /**
     * Schrijft de logregel voor deze verstrekking en wacht op bevestiging. Status blijft
     * `UNSET`: het logboek registreert dat de gegevens verstrekt gaan worden, niet of de
     * downstream ze aannam. Uitzondering: een onbekend doel (config-drift) krijgt hier al
     * `ERROR`, want dan staat de onmogelijkheid al vast vóór er een downstream-call is.
     *
     * @return de logregels die een ERROR-child krijgen als vaststaat dat er niets verstrekt
     *         is; leeg bij een onbekend doel, want die logregel is zelf al de mislukte uitkomst.
     */
    private fun legVerstrekkingVast(
        claim: PublicatieClaim,
        bericht: Bericht,
        downstreamConfig: PublicatieConfig.Downstream?,
    ): List<Logregel> {
        // Recorder is thread-gebonden; leeg 'm voor dit span-beheer begint.
        LogboekWriteFailureRecorder.clear()

        var pendingFailure: Throwable? = null
        val span = processingHandler.startSpan("publicatie-${claim.doel}", Context.current())

        return try {
            val ldvContext = LogboekContext().apply {
                processingActivityId = config.verwerkingsregisterPubliceren()
            }

            zetLdvEnSpanAttributen(claim, bericht, downstreamConfig, ldvContext, span)
            val logregels = processingHandler.addLogboekContextToSpan(span, ldvContext)

            if (downstreamConfig == null) emptyList() else logregels
        } catch (ex: Throwable) {
            pendingFailure = ex
            throw ex
        } finally {
            eindigSpanEnBevestig(span, pendingFailure)
        }
    }

    /** Waarom er niets te publiceren valt: de tekst voor `laatste_fout` en het attribuut in het logboek. */
    private enum class NietTePubliceren(val oorzaak: Mislukoorzaak, val fout: String, val kenmerk: String) {
        ONTBREEKT(Mislukoorzaak.BERICHT_ONTBREEKT, "Bericht niet gevonden", "bericht-niet-gevonden"),
        ONLEESBAAR(Mislukoorzaak.ONLEESBAAR, "Opgeslagen gegevens voldoen niet aan de eisen", "gegevens-onleesbaar"),
    }

    /**
     * Er valt niets te verstrekken: het bericht is weg tussen plan en verwerking, of de opgeslagen
     * gegevens zijn onleesbaar. Over het eerste geval: een hard-delete neemt via CASCADE op
     * bericht_db_id ook de delivery-rij mee, dus die orphan-claim is onbereikbaar. Het
     * live pad hierheen is soft-delete: findByBerichtId filtert verwijderdOp IS NULL,
     * terwijl de delivery-rij blijft bestaan. dataSubject = berichtId (de ontvanger
     * ontbreekt of is niet te vertrouwen) zodat het LDV-record auditbaar blijft zonder lege subject-velden.
     *
     * Hier wordt niets verstrekt, dus de logregel gaat ná de statusmutatie de deur uit;
     * fail-closed kan hier zonder risico op een dubbele levering.
     */
    private fun verwerkZonderVerstrekking(claim: GeclaimdeRij, doel: String, reden: NietTePubliceren) {
        // Zelfde reden als in legVerstrekkingVast: recorder is thread-gebonden.
        LogboekWriteFailureRecorder.clear()

        var pendingFailure: Throwable? = null
        val span = processingHandler.startSpan("publicatie-$doel", Context.current())

        try {
            val ldvContext = LogboekContext().apply {
                processingActivityId = config.verwerkingsregisterPubliceren()
                dataSubjectId = claim.berichtId.toString()
                dataSubjectType = "BERICHT_ID_ONLY"
                status = StatusCode.ERROR
            }

            meldNietTePubliceren(claim, doel, reden)
            claimer.markeerMislukt(
                claim.claimId,
                reden.fout,
                reden.oorzaak,
                volgendePoging = null,
                httpStatus = null,
            )
            // Als attribuut, niet als status-description: de wrapper zet daarna
            // setStatus(status) zonder description en gooit die tekst dus weg.
            span.setAttribute("publicatie.fout", reden.kenmerk)
            processingHandler.addLogboekContextToSpan(span, ldvContext)
        } catch (ex: Throwable) {
            pendingFailure = ex
            throw ex
        } finally {
            eindigSpanEnBevestig(span, pendingFailure)
        }
    }

    private fun meldNietTePubliceren(claim: GeclaimdeRij, doel: String, reden: NietTePubliceren) = when (reden) {
        NietTePubliceren.ONTBREEKT -> log.warnf(
            "Bericht ontbreekt voor claim claimId=%d berichtId=%s; markeer MISLUKT",
            claim.claimId, claim.berichtId,
        )

        // Dezelfde woorden als elke andere definitieve mislukking: daar verwijst de melding naar.
        NietTePubliceren.ONLEESBAAR -> log.errorf(
            "Bericht-publicatie definitief mislukt: berichtId=%s doel=%s claimId=%d categorie=Onleesbaar reden=%s",
            claim.berichtId, doel, claim.claimId, reden.fout,
        )
    }

    /**
     * Sluit de span en consumeert de schrijffout-recorder. Hoort in het `finally` van elk
     * hand-gerold span-blok: anders blijft een schrijffout op de thread staan zodra er
     * binnen het blok iets misgaat, en erft een volgende verwerking op dezelfde thread 'm.
     *
     * [pendingFailure] bepaalt of een schrijffout mag gooien — een propagerende fout, ook
     * een Error, mag niet gemaskeerd worden door een LDV-fout er overheen.
     */
    private fun eindigSpanEnBevestig(span: Span, pendingFailure: Throwable?) {
        try {
            span.end()
        } catch (ex: Throwable) {
            if (pendingFailure == null) throw ex

            pendingFailure.addSuppressed(ex)
        } finally {
            processingHandler.enforceWriteAcknowledgement(throwOnFailure = pendingFailure == null)
        }
    }

    /**
     * LDV-attributen voor verwerkingsactiviteit "publiceren": ontvanger als
     * dataSubject, gestripte downstream-URL als foreign_operation.processor.
     */
    private fun zetLdvEnSpanAttributen(
        claim: PublicatieClaim,
        bericht: Bericht,
        downstreamConfig: PublicatieConfig.Downstream?,
        ldvContext: LogboekContext,
        span: Span,
    ) {
        if (downstreamConfig == null) {
            // Bij een onbekend doel staat de onmogelijkheid van deze verstrekking al vast
            // op schrijfmoment — anders dan bij een gewone verstrekking, waarvan de
            // uitkomst nog open is totdat de downstream-call is gedaan. De logregel mag
            // dan niet op UNSET (= geen fout) blijven staan.
            ldvContext.status = StatusCode.ERROR

            if (onbekendDoelWarnLimiter.magEmitten(claim.doel)) {
                // Config-drift: doel staat in outbox-rij maar niet meer in config →
                // eindeloze retry tegen `<onbekend>`-URL. Warn (gedempt door
                // onbekendDoelWarnLimiter) zodat ops het lek dicht vóór de pogingen op zijn.
                log.warnf(
                    "Doel '%s' niet (meer) in config.downstreams — claim wordt MISLUKT-gemarkeerd via DownstreamClient (claimId=%d)",
                    claim.doel.key, claim.claimId,
                )
            }
        }

        val downstreamUrl = downstreamConfig?.url()?.let { url ->
            gestripteDownstreamUrls.computeIfAbsent("${claim.doel.key}|$url") {
                stripUrlGeheimen(url, claim.doel)
            }
        } ?: "<onbekend>"

        ldvContext.dataSubjectId = bericht.ontvanger.waarde
        ldvContext.dataSubjectType = bericht.ontvanger.type.name
        span.setAttribute("dpl.core.foreign_operation.processor", downstreamUrl)
        span.setAttribute("publicatie.doel", claim.doel.key)
        span.setAttribute("publicatie.bericht_id", claim.berichtId.toString())
        span.setAttribute("publicatie.poging", claim.pogingen + 1L)
    }

    private fun verwerkGeslaagd(claim: PublicatieClaim, nu: Instant) {
        try {
            claimer.markeerGeslaagd(claim.claimId, nu)
        } catch (ex: IllegalStateException) {
            // 2xx ontvangen maar status niet bijgewerkt → gegarandeerd
            // duplicate-send volgende ronde; ops moet dit kunnen correleren.
            log.errorf(
                ex,
                "Duplicate-send venster: HTTP 2xx ontvangen maar markeerGeslaagd faalde; berichtId=%s doel=%s",
                claim.berichtId, claim.doel,
            )
            throw ex
        }

        log.debugf(
            "Bericht gepubliceerd: berichtId=%s doel=%s pogingen=%d",
            claim.berichtId, claim.doel, claim.pogingen + 1,
        )
    }

    private fun verwerkMislukt(
        claim: PublicatieClaim,
        resultaat: DownstreamResultaat.Mislukt,
        nu: Instant,
        downstreamConfig: PublicatieConfig.Downstream?,
    ) {
        // Geen downstreamConfig (config-drift) → null volgendePoging → terminal
        // MISLUKT; dat klopt, een onbekend doel is een non-herstelbare config-fout.
        val volgendePoging = downstreamConfig?.let { dc ->
            RetryBeleid.volgendePoging(
                nu = nu,
                pogingenNaFout = claim.pogingen + 1,
                maxPogingen = dc.maxPogingen(),
                basis = dc.backoff().basis(),
                plafond = dc.backoff().plafond(),
                claimId = claim.claimId,
                herstelbaar = resultaat.herstelbaar,
                retryAfter = resultaat.retryAfter,
            )
        }
        val transactie = resultaat.transactionId?.let { " (Fsc-Transaction-Id=$it)" }.orEmpty()
        val gesaneerdeReden = FoutBeschrijving.saneer(resultaat.reden) + transactie
        val logreden = FoutBeschrijving.saneer(resultaat.logreden) + transactie

        val httpStatus = (resultaat as? DownstreamResultaat.HttpFout)?.statusCode

        claimer.markeerMislukt(claim.claimId, gesaneerdeReden, Mislukoorzaak.van(resultaat), volgendePoging, httpStatus)

        if (volgendePoging == null) {
            log.errorf(
                "Bericht-publicatie definitief mislukt: berichtId=%s doel=%s pogingen=%d categorie=%s reden=%s",
                claim.berichtId, claim.doel, claim.pogingen + 1,
                resultaat::class.simpleName, logreden,
            )
        } else {
            log.warnf(
                "Bericht-publicatie mislukt; retry gepland: berichtId=%s doel=%s pogingen=%d volgendePoging=%s categorie=%s reden=%s",
                claim.berichtId, claim.doel, claim.pogingen + 1, volgendePoging,
                resultaat::class.simpleName, logreden,
            )
        }
    }

    /**
     * Strip userinfo en query uit [url] zodat een eventuele API-key niet als
     * span-attribuut lekt. Path-segmenten blijven (credentials in URL-paths schendt
     * de conventie in `docs/operator-handleiding.md`). Bij parse-fout: warn + marker;
     * smal `IllegalArgumentException` zodat OOM/StackOverflow niet gemaskeerd worden.
     */
    private fun stripUrlGeheimen(url: String, doel: Publicatiedoel): String = try {
        val parsed = java.net.URI.create(url)
        java.net.URI(
            parsed.scheme,
            null, // userInfo
            parsed.host,
            parsed.port,
            parsed.path,
            null, // query
            null, // fragment
        ).toString()
    } catch (ex: IllegalArgumentException) {
        log.warnf(ex, "Downstream-URL niet parseerbaar voor LDV-strip: doel=%s", doel)
        "<unparseable>"
    }

    companion object {
        /**
         * Cooldown voor de "doel niet meer in config"-warn: 5 min ≈ 5 pollrondes bij
         * default-interval 60s. Public zodat tests de waarde niet hoeven te dupliceren.
         */
        val ONBEKEND_DOEL_WARN_COOLDOWN: java.time.Duration = java.time.Duration.ofMinutes(5)
    }
}
