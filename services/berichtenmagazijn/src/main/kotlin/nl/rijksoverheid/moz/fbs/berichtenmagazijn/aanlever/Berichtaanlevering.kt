package nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever

import io.opentelemetry.api.trace.Span
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.context.Context as OtelContext
import jakarta.enterprise.context.ApplicationScoped
import nl.mijnoverheidzakelijk.ldv.exporter.LogboekWriteFailureRecorder
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekContext
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekWriteException
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.Logregel
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.ProcessingHandler
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekMeting
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekafwijkingen
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.MislukteUitkomst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Commituitkomst
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieConfig
import nl.rijksoverheid.moz.fbs.common.FoutBeschrijving
import nl.rijksoverheid.moz.fbs.common.LdvFoutSamenvatting
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import nl.rijksoverheid.moz.fbs.kern.identificatie.IdentificatienummerType
import org.jboss.logging.Logger
import java.time.Instant

/** Wat er aangeleverd wordt, nog niet gecontroleerd. Geen data class: een `toString` zou de ontvanger tonen. */
class Aanleverinvoer(
    val afzender: String,
    val ontvangerType: IdentificatienummerType,
    val ontvangerWaarde: String,
    val onderwerp: String,
    val inhoud: String,
    val publicatietijdstip: Instant? = null,
    val bijlagen: List<BijlageInvoer> = emptyList(),
)

/** De keten waar een aanlevering uit voortkomt: de aanroeper stuurde een `traceparent`, met [processor] als die bekend is. */
class Ketenherkomst(val processor: String?)

/**
 * Levert een bericht aan: controleren, vastleggen in het logboek en opslaan, in die volgorde. Zowel de
 * Aanlever API als het magazijnportaal gaat hierlangs, zodat voor beide dezelfde controles en hetzelfde
 * logboek gelden.
 *
 * **Geen `@Logboek`-annotatie**: die interceptor zet `processingActivityId` op een
 * hardcoded annotation-value, wat config-driven URI's onmogelijk maakt. Daarom zelf
 * span-management (zoals [nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieClaimVerwerker]),
 * met de processingActivityId-bron op één plek (config) — en daarmee ook zelf de
 * schrijffout-recorder legen en de acknowledgement afdwingen, werk dat de interceptor
 * normaliter voor zijn rekening neemt.
 *
 * Vraagt een actieve request context met de safe defaults van de [LogboekContext] erin.
 *
 * **Inbound W3C `traceparent` wordt als parent geadopteerd** ([OtelContext.current]):
 * de keten loopt door zodat een aanlever-request cross-organisatie traceerbaar
 * blijft (Logboek Dataverwerkingen). Bij de Aanlever API zitten authenticatie en
 * TLS-terminatie aan de clusterrand (mTLS PKIoverheid / OAuth, edge-gateway), dus die
 * upstream is vertrouwd en de inzage-entry voor LDV ligt daar. Een verzoek van het
 * portaal is al getoetst op de beheerpoort.
 */
@ApplicationScoped
class Berichtaanlevering(
    private val opslagService: BerichtOpslagService,
    private val logboekContext: LogboekContext,
    private val processingHandler: ProcessingHandler,
    private val publicatieConfig: PublicatieConfig,
    private val afwijkingen: Logboekafwijkingen,
) {

    private val log = Logger.getLogger(Berichtaanlevering::class.java)
    private val mislukteUitkomst = MislukteUitkomst(processingHandler, afwijkingen)

    fun leverAan(invoer: Aanleverinvoer, herkomst: Ketenherkomst? = null): Bericht {
        val (bericht, logregels) = valideerEnLegVast(invoer, herkomst)

        // Pas opslaan nadat de logregel bevestigd is. Andersom zou een aanlevering die
        // niet in het logboek kwam tóch een bericht én outbox-leveringen achterlaten: de
        // aanleveraar krijgt dan een 500 en levert opnieuw aan, met een nieuw berichtId
        // en dus een nieuwe CloudEvent-id waarop downstream-dedup niet aanslaat.
        //
        // Throwable: ook na een Error leest de logregel zonder uitkomst als geslaagd.
        try {
            opslagService.slaBerichtOp(bericht, invoer.bijlagen)
        } catch (ex: Throwable) {
            val kenmerken = "aanleveren berichtId=${bericht.berichtId}"

            if (Commituitkomst.onzeker(ex)) {
                // Het bericht kan toch zijn opgeslagen; "mislukt" zou dan te weinig registreren.
                log.warnf(
                    "%s: uitkomst van de opslag onzeker na %s (SQLState %s); " +
                        "geen mislukte uitkomst in het logboek (%s)",
                    OPSLAG_ONZEKER_ALERT_TOKEN,
                    ex.javaClass.name,
                    Commituitkomst.sqlStates(ex).ifEmpty { listOf("onbekend") }.joinToString(),
                    kenmerken,
                )
                afwijkingen.meld(LogboekMeting.Waarschuwing.OPSLAG_ONZEKER, kenmerken)
            } else {
                mislukteUitkomst.legZekereFoutVast(logregels, ex, kenmerken)
            }

            throw ex
        }

        return bericht
    }

    private data class VastgelegdeAanlevering(val bericht: Bericht, val logregels: List<Logregel>)

    /**
     * Valideert de aanlevering en legt de voorgenomen verwerking vast in het logboek.
     * Keert pas terug als de logregel bevestigd is; een [LogboekWriteException] betekent
     * dat er niets opgeslagen wordt. De logregel kan er dan toch staan, als alleen de
     * bevestiging van de database te laat kwam.
     *
     * De logregel beschrijft daarmee het voornemen, niet de uitkomst. Mislukt de opslag
     * daarna, dan krijgen de teruggegeven logregels een ERROR-child via [MislukteUitkomst].
     */
    private fun valideerEnLegVast(
        invoer: Aanleverinvoer,
        herkomst: Ketenherkomst?,
    ): VastgelegdeAanlevering {
        // De recorder is thread-gebonden en deze klasse doet zijn eigen span-beheer:
        // zonder legen kan een schrijffout van een eerder request op deze pooled thread
        // dit request laten falen.
        LogboekWriteFailureRecorder.clear()

        // Span en LDV-context binnen try zodat een latere config-throw geen
        // span-leak veroorzaakt; finally end()'t altijd.
        var pendingFailure: Throwable? = null
        var logregels: List<Logregel> = emptyList()
        val span = processingHandler.startSpan("aanleveren-bericht", OtelContext.current())

        val bericht = try {
            // processingActivityId vóór de eerste mogelijke fout zetten zodat
            // addLogboekContextToSpan in finally niet faalt. dataSubjectId/-Type krijgen
            // hieronder de gevalideerde ontvanger (tot dan: safe defaults van de aanroeper).
            logboekContext.processingActivityId = publicatieConfig.verwerkingsregisterAanleveren()

            span.makeCurrent().use { _ ->
                val bericht = opslagService.valideerAanlevering(
                    afzender = invoer.afzender,
                    ontvangerType = invoer.ontvangerType,
                    ontvangerWaarde = invoer.ontvangerWaarde,
                    onderwerp = invoer.onderwerp,
                    inhoud = invoer.inhoud,
                    publicatietijdstip = invoer.publicatietijdstip,
                    bijlagen = invoer.bijlagen,
                )

                // dataSubject pas na domein-validatie zetten (geen ongevalideerde input
                // in de AVG-context). type.name (BSN/KVK/RSIN) i.p.v. de rol "ontvanger"
                // zodat aanleveren- en publiceren-records op dezelfde taxonomie correleren.
                logboekContext.dataSubjectId = bericht.ontvanger.waarde
                logboekContext.dataSubjectType = bericht.ontvanger.type.name

                bericht
            }
        } catch (ex: Throwable) {
            // Throwable: ook bij een Error moet de logregel de fout dragen, en mag een
            // schrijffout van het logboek hem niet vervangen.
            pendingFailure = ex
            span.setStatus(StatusCode.ERROR)
            throw ex
        } finally {
            logregels = koppelLdvContextEnEindigSpan(span, herkomst, pendingFailure)
        }

        return VastgelegdeAanlevering(bericht, logregels)
    }

    /**
     * Geeft de bevestigde logregels terug, voor [MislukteUitkomst]. Met een [pendingFailure]
     * gooit de aanroeper hoe dan ook en is de lijst niet van belang.
     */
    private fun koppelLdvContextEnEindigSpan(span: Span, herkomst: Ketenherkomst?, pendingFailure: Throwable?): List<Logregel> {
        try {
            // foreign_operation.processor-attribuut equivalent aan LogboekInterceptor
            // — alleen koppelen als upstream een traceparent stuurde.
            if (herkomst != null) {
                span.setAttribute(
                    "dpl.core.foreign_operation.processor",
                    FoutBeschrijving.saneer(herkomst.processor),
                )
            }

            val logregels = try {
                // Alleen het type van de fout gaat mee: de wrapper zet exception.message op
                // dezelfde child-spans die dpl.core.data_subject_id dragen, en die rijen
                // gaan bij een inzageverzoek naar buiten.
                processingHandler.addLogboekContextToSpan(
                    span,
                    logboekContext,
                    pendingFailure?.let(LdvFoutSamenvatting::van),
                )
            } finally {
                span.end()
            }

            // Fail-closed: een aanlevering die niet in het logboek kwam, telt niet als
            // uitgevoerd — deze methode draait vóór de opslag, dus een schrijffout houdt
            // het bericht uit de database. Propageert er al een functionele fout, dan mag
            // een schrijffout die niet maskeren: die fout moet de aanleveraar bereiken.
            processingHandler.enforceWriteAcknowledgement(throwOnFailure = pendingFailure == null)

            return logregels
        } catch (ex: Throwable) {
            // Deze methode draait vanuit een finally-blok. Gooien terwijl er al een fout
            // propageert zou die vervángen, waardoor de aanleveraar de domeinfout niet
            // meer ziet; de LDV-fout gaat dan mee als suppressed. Throwable: een afwijkende
            // wrapper-versie op het classpath meldt zich als LinkageError.
            if (pendingFailure == null) throw ex

            pendingFailure.addSuppressed(ex)
            log.errorf(
                Foutspoor.van(ex),
                "LDV-logregel voor aanleveren mislukt terwijl er al een fout propageert (categorie=%s)",
                ex.javaClass.simpleName,
            )

            return emptyList()
        }
    }

    internal companion object {
        /** Stabiel token voor alert-routing op een opslag waarvan de uitkomst niet vaststaat. */
        const val OPSLAG_ONZEKER_ALERT_TOKEN = "LDV_OPSLAG_ONZEKER"
    }
}
