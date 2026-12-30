package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import io.opentelemetry.api.trace.Span
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.berichtensessiecache.Sessiecache
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Bericht as CacheBericht
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.api.model.Bericht
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.kern.identificatie.Identificatienummer
import org.jboss.logging.Logger
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/**
 * Bericht-detail uit de in-process [Sessiecache]-facade, aangevuld met de berichttekst
 * uit het bronmagazijn; bijlagen als passthrough uit het magazijn. `haalBijlage` levert
 * [BijlageInhoud]: de resource zet mimeType, bestandsnaam en lengte op request-properties
 * zodat [BijlageContentTypeFilter] de response-headers zet.
 *
 * Een bijlage gaat niet in zijn geheel door de heap: het magazijn staat er een toe tot 25 MiB,
 * en dat per gelijktijdige download. `haalBijlage` leest alleen het begin
 * ([BijlageInhoud.BEGIN_BYTES]); de rest streamt de resource door.
 *
 * Magazijn-fouten zijn op beide paden status-behoudend: een echte 4xx propageert zodat
 * OpenAPI-404 en LDV-audittrail kloppen, 5xx en transport-fouten worden 502. De twee paden
 * bereiken dat langs verschillende weg: de tekst-call via [mapUpstreamFout], de bijlage-call
 * met een eigen mapping op `response.status` — een `Response`-returntype schakelt de
 * exception-mapper van de client uit, en levert daarbij de extra tak "2xx zónder
 * Content-Type → 502".
 *
 * Routering: het bericht-detail (uit de cache, niet een client-id — anders kon een
 * aanvaller tekst of bijlages uit een vreemd magazijn opvragen) levert het bron-`magazijnId`
 * waarmee [MagazijnRouter] de juiste magazijn-URL kiest, zowel voor de berichttekst als
 * voor de bijlage-bytes.
 */
@ApplicationScoped
class BerichtOphaalService(
    private val sessiecache: Sessiecache,
    private val magazijnRouter: MagazijnRouter,
    private val afzendernamen: Afzendernamen,
    private val meting: DoorstuurMeting,
) {
    fun haalBericht(xOntvanger: String, magazijnId: String, berichtId: UUID): Bericht {
        val domeinBericht = zoekBerichtInCache(xOntvanger, magazijnId, berichtId)
            ?: throw berichtOnbekend()

        return UitvraagDtoMapper.toApiBericht(
            domeinBericht,
            afzenderNaam = afzendernamen.naamVoor(domeinBericht),
            inhoud = haalInhoud(xOntvanger, berichtId, domeinBericht.magazijnId),
        )
    }

    /**
     * De berichttekst staat niet in de cache: die blijft bij de bron tot de ontvanger het
     * bericht opent. Routeren op het `magazijnId` uit het gecachete bericht: de vraag bepaalt
     * wélk bericht, maar alleen een bericht dat de cache voor deze ontvanger kent, leidt naar
     * een magazijn — zo kan een aanroeper geen tekst uit een vreemd magazijn opvragen.
     *
     * Gevolg van het niet-vooruit-kopiëren: bij een onbereikbaar bronmagazijn is dit ene
     * bericht niet te openen, terwijl de lijst gewoon zichtbaar blijft.
     *
     * Een 404 laat de cache-entry bewust staan. Zelfherstel zou een schrijfactie op een
     * leespad zijn en zou een routeringsfout maskeren als "bericht bestaat niet meer"; de
     * volgende ophaalronde of het opruimen na de laatste sessie ruimt de entry op. De logregel
     * hieronder is wat het onderscheid mogelijk maakt.
     */
    private fun haalInhoud(xOntvanger: String, berichtId: UUID, magazijnId: String): String {
        val magazijn = magazijnRouter.forMagazijn(magazijnId)

        val detail = try {
            mapUpstreamFout(log, MAGAZIJN_DETAIL) {
                meting.meet(magazijnId, ::beoordeel) { magazijn.bericht(xOntvanger, berichtId) }
            }
        } catch (e: WebApplicationException) {
            // mapUpstreamFout logt zijn eigen 502-gevallen; een propagerende 4xx ging tot nu toe
            // ongelogd de deur uit. Sinds het openen van een bericht een magazijn-aanroep doet is
            // dat de faalklasse die élke klik raakt: een verkeerde grant of een ontvanger-mismatch
            // maakt elk bericht onopenbaar zonder dat hier iets van te zien is. Geen X-Ontvanger
            // in de log — dat is een BSN/RSIN.
            if (!isUpstreamStoring(e)) {
                log.warnf(
                    "%s: magazijn gaf %d (berichtId=%s magazijnId=%s)",
                    MAGAZIJN_DETAIL,
                    e.response.status,
                    berichtId,
                    magazijnId,
                )
            }

            throw e
        }

        // Het contract eist een niet-lege tekst. Levert een magazijn er tóch een, dan is een leeg
        // scherm niet van een leeg bericht te onderscheiden; luid falen is hier het bruikbare
        // signaal, voor de gebruiker en voor de beheerder van dat magazijn.
        val inhoud = detail?.inhoud

        if (inhoud.isNullOrBlank()) {
            log.errorf("%s: magazijn leverde lege berichttekst (berichtId=%s magazijnId=%s) → 502", MAGAZIJN_DETAIL, berichtId, magazijnId)

            throw upstreamBadGateway("$MAGAZIJN_DETAIL: lege berichttekst")
        }

        return inhoud
    }

    /** Zonder tekst is het antwoord niet bruikbaar, ook al was het een 200. */
    private fun beoordeel(detail: MagazijnBerichtInhoud?): DoorstuurMeting.Uitkomst =
        if (detail?.inhoud.isNullOrBlank()) DoorstuurMeting.Uitkomst.FOUTANTWOORD else DoorstuurMeting.Uitkomst.GESLAAGD

    fun haalBijlage(xOntvanger: String, magazijnId: String, berichtId: UUID, bijlageId: UUID): BijlageInhoud {
        // Lookup-then-route: cache is authoritative voor welk magazijn de
        // bron is. De extra cache-read is acceptabel: Redis is snel en
        // het bericht-detail is hoe dan ook nodig om de bijlage-toegang te
        // autoriseren (een misser op de cache wordt hier de 404 of 410 van de
        // client, i.p.v. te lekken via een 502).
        val bericht = zoekBerichtInCache(xOntvanger, magazijnId, berichtId)
            ?: throw berichtOnbekend()
        val magazijn = magazijnRouter.voorBijlagen(bericht.magazijnId)

        // De naam komt uit hetzelfde bericht-detail, niet uit de `Content-Disposition`
        // van het magazijn: die is daar al gesaneerd en gecodeerd, en terugparsen zou
        // dat moeten omkeren. Kent de cache de bijlage niet, dan gaan de bytes zonder
        // naam de deur uit — of ze bestaan, blijft het oordeel van het magazijn.
        val bestandsnaam = bericht.bijlagen.firstOrNull { it.bijlageId == bijlageId }?.naam

        val doorsturing = meting.start(bericht.magazijnId)

        val response = vraagBijlage(magazijn, doorsturing, xOntvanger, bericht, bijlageId)

        // Bij het doorgeven van de rest gaat de response mee in de BijlageInhoud, die hem dan sluit.
        var doorgegeven = false

        try {
            // Primair mappingpad: bij een `Response`-returntype geeft de REST-client de
            // upstream-status rauw terug (gooit niet), dus elke niet-2xx komt hier langs.
            // magazijnFout propageert 4xx status-behoudend en mapt de rest (ook een 3xx, die
            // anders als bijlage onder een 200 zou doorgaan) → 502.
            if (response.status !in 200..299) {
                doorsturing.klaar(DoorstuurMeting.uitkomstVan(response.status))

                // Een 4xx geeft de afnemer zelf te zien; de rest wordt een 502 die zonder deze regel
                // nergens de status van het magazijn noemt.
                if (response.status !in 400..499) {
                    log.errorf("magazijn-bijlage: magazijn gaf %d → 502 (berichtId=%s magazijnId=%s)", response.status, berichtId, bericht.magazijnId)
                }

                throw magazijnFout(response.status)
            }

            // Pak de raw Content-Type-header (niet `response.mediaType`, die
            // parsed naar `MediaType?` en geeft null bij een ongeldig MIME-type;
            // de fail-closed-fallback in [BijlageContentTypeFilter] hoort die
            // case af te handelen). Volledig ontbrekende header is hier wel
            // een echte upstream-bug → 502.
            val mimeType = response.getHeaderString("Content-Type")

            if (mimeType == null) {
                doorsturing.klaar(DoorstuurMeting.Uitkomst.FOUTANTWOORD)

                throw upstreamBadGateway("magazijn-bijlage zonder Content-Type")
            }

            // Het begin lezen kan zelf falen (bv. op een afgekapte/corrupte stream). Dat is een
            // upstream-storing, niet onze fout → 502; zonder deze wrap zou het als 500 naar de
            // UncaughtExceptionMapper lekken. Het gebeurt nog binnen de @Logboek-methode, dus de
            // logregel krijgt de fout mee.
            val (bron, begin) = try {
                doorsturing.tijdens {
                    val bron = response.readEntity(InputStream::class.java)

                    bron to bron.readNBytes(BijlageInhoud.BEGIN_BYTES)
                }
            } catch (e: ProcessingException) {
                throw leesfout(e, berichtId, bericht.magazijnId)
            } catch (e: IOException) {
                throw leesfout(e, berichtId, bericht.magazijnId)
            }

            // readNBytes geeft alleen bij het einde van de stream minder dan gevraagd.
            if (begin.size < BijlageInhoud.BEGIN_BYTES) {
                doorsturing.klaar(DoorstuurMeting.Uitkomst.GESLAAGD)

                return BijlageInhoud(mimeType, bestandsnaam, begin.size.toLong(), begin, rest = null, magazijnResponse = null)
            }

            doorgegeven = true
            doorsturing.beantwoord()

            return BijlageInhoud(mimeType, bestandsnaam, lengteVan(response), begin, rest = bron, magazijnResponse = response) { fout ->
                if (fout == null) doorsturing.klaar(DoorstuurMeting.Uitkomst.GESLAAGD) else doorsturing.klaar(fout)
            }
        } finally {
            // Een falende close mag de echte fout niet maskeren (vandaar runCatching),
            // maar op warn: een aanhoudend faaltje hier betekent een lekkende connection
            // pool en moet in prod zichtbaar zijn, niet onder debug verdwijnen.
            if (!doorgegeven) {
                runCatching { response.close() }
                    .onFailure { log.warnf(it, "kon upstream-response niet sluiten na magazijn-bijlage-read (mogelijk connectie-pool-lek)") }
            }
        }
    }

    private fun vraagBijlage(
        magazijn: MagazijnClient,
        doorsturing: DoorstuurMeting.Doorsturing,
        xOntvanger: String,
        bericht: CacheBericht,
        bijlageId: UUID,
    ): Response {
        // `bijlage` heeft een `Response`-returntype: dán past de Quarkus REST-client
        // géén default exception-mapper toe en geeft elke upstream-status (ook >=400)
        // rauw terug. De statusgebaseerde mapping gebeurt daarom in
        // [haalBijlage] op `response.status` (de niet-2xx-tak), níet hier. Dit try/catch dekt alleen de
        // randgevallen waarin de client tóch gooit: een transport-storing vóór het
        // HTTP-antwoord komt als ProcessingException, en een proxy-/client-laag kan een
        // WebApplicationException gooien. In beide gevallen sluiten we de eventuele
        // upstream-response (connectie-lek) en mappen 4xx status-behoudend / rest → 502.
        return try {
            doorsturing.tijdens { magazijn.bijlage(xOntvanger, bericht.berichtId, bijlageId) }
        } catch (e: WebApplicationException) {
            val status = e.response?.status

            // Sluit de upstream-response: een WAE van de REST-client kan een open
            // verbinding/stream vasthouden; niet sluiten lekt connecties uit de pool
            // bij fout-traffic. Een falende close mag de re-throw van de echte fout niet
            // overschaduwen — vandaar runCatching — maar wordt op debug gelogd zodat een
            // pool-lek bij diagnose (dev/test, of prod met verhoogd logniveau) zichtbaar is.
            runCatching { e.response?.close() }
                .onFailure { log.debugf(it, "kon upstream-response niet sluiten na magazijn-bijlage-WAE") }

            // Allowlist (consistent met isUpstreamStoring in [UpstreamFault]):
            // alleen een echte 4xx propageert status-behoudend; geen response
            // (transport-fout) én elke non-4xx-status (3xx/5xx/onverwacht) → 502.
            // Altijd loggen vóór re-throw.
            if (status == null || status !in 400..499) {
                log.errorf(
                    e,
                    "magazijn-bijlage upstream-fout (status=%s) → 502 (berichtId=%s magazijnId=%s)",
                    status?.toString() ?: "geen response",
                    bericht.berichtId,
                    bericht.magazijnId,
                )

                throw magazijnFout(502)
            }

            throw magazijnFout(status)
        } catch (e: ProcessingException) {
            log.errorf(e, "magazijn-bijlage transport-fout → 502 (berichtId=%s magazijnId=%s)", bericht.berichtId, bericht.magazijnId)

            throw magazijnFout(502)
        }
    }

    /** De logregel van `getBijlage` krijgt deze fout zelf mee; de `trace_id:span_id` koppelt de twee. */
    private fun leesfout(e: Exception, berichtId: UUID, magazijnId: String): WebApplicationException {
        val logregel = Span.current().spanContext
        log.errorf(
            e,
            "magazijn-bijlage body-read mislukt (afgekapte/corrupte stream) → 502 (berichtId=%s magazijnId=%s) [%s:%s]",
            berichtId,
            magazijnId,
            logregel.traceId,
            logregel.spanId,
        )

        return magazijnFout(502)
    }

    /**
     * De `Content-Length` van het magazijn, als die een geldig getal is. De client leest nooit meer
     * dan dat; komt er minder, dan breekt het antwoord af en ziet de afnemer een onvolledige
     * download.
     */
    private fun lengteVan(response: Response): Long? =
        response.getHeaderString("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it >= 0 }

    private fun zoekBerichtInCache(xOntvanger: String, magazijnId: String, berichtId: UUID) =
        leesUitCache(log, "cache-bericht-lookup (berichtId=$berichtId magazijnId=$magazijnId)") {
            sessiecache.bericht(Identificatienummer.fromHeader(xOntvanger), magazijnId, berichtId)
        }

    private fun berichtOnbekend() =
        FbsFoutException(Foutcode.BERICHT_ONBEKEND, Response.Status.NOT_FOUND, "Bericht niet gevonden")

    // 401 niet via NotAuthorizedException: diens enige String-constructor vult een
    // WWW-Authenticate-challenge i.p.v. een message. Een expliciete fout met 401-status geeft
    // de juiste status zonder een nepwaarde in de challenge-header.
    private fun magazijnFout(status: Int): WebApplicationException = when (status) {
        401 -> FbsFoutException(Foutcode.GEEN_TOEGANG, Response.Status.UNAUTHORIZED, "magazijn-bijlage 401")
        403 -> FbsFoutException(Foutcode.GEEN_TOEGANG, Response.Status.FORBIDDEN, "magazijn-bijlage 403")
        // Het magazijn filtert een verwijderd bericht al in zijn query weg, vóór de eigenaar-check.
        // Een eigen kenmerk voor "verwijderd" zou hier dus het bestaan van andermans bericht
        // verraden; een magazijn-404 op de bytes blijft daarom onbekend. Het onderscheid dat de
        // client wél krijgt komt uit de cache-lookup hierboven, die per ontvanger gesleuteld is.
        404 -> berichtOnbekend()
        // Ook een upstream-410: die kan alleen van een tussenliggende schakel komen (het magazijn
        // geeft hem op dit pad niet) en zou via de statusterugval anders alsnog als "verwijderd"
        // bij de client landen.
        410 -> berichtOnbekend()
        in 400..499 -> WebApplicationException("magazijn-bijlage 4xx ($status)", status)
        else -> upstreamBadGateway("magazijn-bijlage niet-2xx ($status)")
    }

    private companion object {
        private val log: Logger = Logger.getLogger(BerichtOphaalService::class.java)

        /** Log-context van de tekst-call; één waarde zodat de regels bij elkaar te zoeken zijn. */
        private const val MAGAZIJN_DETAIL = "magazijn-bericht-detail"
    }
}
