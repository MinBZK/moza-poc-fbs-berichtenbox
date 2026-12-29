package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import io.vertx.core.http.HttpClosedException
import jakarta.ws.rs.ProcessingException
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.berichtensessiecache.SessiecacheException
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.kern.exception.Foutspoor
import org.jboss.logging.Logger
import java.time.Duration

/**
 * Uniforme upstream-fout-mapping voor calls naar de sessiecache-facade én het magazijn.
 *
 * Allowlist: alleen een echte client-/contract-`4xx` (400..499) propageert 1-op-1
 * (bv. een 404 of 409 van het magazijn); al het andere — geen response
 * (transport-storing) en elke non-4xx-status (1xx/3xx/5xx) — wordt 502. Rationale:
 * voor een server-naar-server client is een lekkende non-4xx geen begrijpelijk
 * contract, dus telt als upstream-storing. Zo blijft "502 = upstream-fout, niet onze
 * fout" overal gelden en wordt on-call bij een Redis-/magazijn-storing niet de
 * uitvraag-service in gestuurd. Toegepast op alle lees- én schrijf-paden (zie
 * [BerichtOphaalService], [BerichtenlijstService], [BerichtBeheerService]).
 */
internal inline fun <T> mapUpstreamFout(log: Logger, context: String, block: () -> T): T =
    try {
        block()
    } catch (e: WebApplicationException) {
        if (!isUpstreamStoring(e)) throw hertaalMagazijnFout(e)

        // isUpstreamStoring liet door: óf geen response (transport-fout vóór
        // HTTP-antwoord) óf een non-4xx-status (3xx/5xx/onverwacht). Log eerlijk welke
        // van de twee mét de status, anders zet "upstream → 502" een debugger op het
        // verkeerde been bij een timeout vs. een onverwachte 3xx. Het spoor en niet de exceptie:
        // een antwoord dat de client niet kon lezen, komt hier als 200 binnen met de Jackson-fout
        // als cause, en die citeert het token dat niet paste.
        if (e.response == null) {
            log.errorf(Foutspoor.van(e), "%s: upstream zonder response (transport-fout) → 502", context)
        } else {
            log.errorf(Foutspoor.van(e), "%s: upstream non-4xx (status=%d) → 502", context, e.response.status)
        }

        throw upstreamBadGateway(context)
    } catch (e: ProcessingException) {
        throw transportfout(log, context, e)
    } catch (e: HttpClosedException) {
        // De connection viel weg tijdens het antwoord; de client geeft die van Vert.x kaal door.
        throw transportfout(log, context, e)
    }

internal fun transportfout(log: Logger, context: String, e: RuntimeException): WebApplicationException {
    log.errorf(Foutspoor.van(e), "%s: upstream transport-fout → 502", context)

    return upstreamBadGateway(context)
}

/**
 * Allowlist-predicaat: `true` = upstream-storing (→ 502), `false` = propageerbare
 * client-/contract-`4xx`. Geen response = transport-fout (call brak af vóór een
 * HTTP-antwoord). Een aanwezige non-4xx-status (1xx/3xx/5xx/onverwacht) telt óók
 * als storing — voor een server-naar-server-client is dat geen begrijpelijk
 * contract. Naam dekt bewust méér dan transport-fouten; zie de allowlist hierboven.
 */
/**
 * Geeft een propageerbare magazijn-`4xx` het kenmerk dat bij de situatie hoort.
 *
 * De REST-client levert een kale [WebApplicationException]; het `type` uit het magazijn-antwoord
 * gaat daarbij verloren. Zonder deze hertaling zou dezelfde situatie twee kenmerken opleveren:
 * een `PATCH` op een onbekend bericht meldt `niet-gevonden` wanneer het magazijn de misser
 * opmerkt, en `bericht-onbekend` wanneer de cache dat doet. Eén endpoint hoort één kenmerk per
 * situatie te geven, ongeacht welke laag het merkte.
 *
 * Alleen de statussen die over een bericht gaan; de rest houdt de terugval van de mapper.
 */
internal fun hertaalMagazijnFout(e: WebApplicationException): WebApplicationException {
    if (e is FbsFoutException) return e

    val foutcode = when (e.response?.status) {
        404 -> Foutcode.BERICHT_ONBEKEND
        410 -> Foutcode.BERICHT_VERWIJDERD
        401, 403 -> Foutcode.GEEN_TOEGANG
        else -> return e
    }

    // De vaste uitleg van de code en niet de message van de REST-client: die luidt "Received:
    // 'Gone, status code 410' when invoking REST Client method: 'nl…MagazijnClient#patchBericht'"
    // en zet daarmee onze pakket- en klassenamen in een antwoord dat naar buiten gaat. De
    // sanering in de mapper haalt stacktraces en bestandspaden weg, geen volledig gekwalificeerde
    // klassenamen.
    return FbsFoutException(
        foutcode,
        Response.Status.fromStatusCode(e.response.status),
        foutcode.uitleg,
        e,
    )
}

internal fun isUpstreamStoring(e: WebApplicationException): Boolean {
    val status = e.response?.status ?: return true

    return status !in 400..499
}

// Jakarta REST 3.1 kent geen BadGatewayException; een expliciete WAE met
// 502-status geeft downstream dezelfde semantiek. Canonieke 502-helper voor de
// hele uitvraag-service. Geef waar beschikbaar de onderliggende fout als cause
// mee zodat exception-keten-gebaseerde logging de oorzaak niet verliest.
internal fun upstreamBadGateway(detail: String, cause: Throwable? = null): WebApplicationException =
    FbsFoutException(Foutcode.KETEN_FOUT, Response.Status.BAD_GATEWAY, detail, cause)

/**
 * Of een cache-fout een upstream-storing is (de cache zelf hapert) dan wel een client-/
 * contract-aanwijzing die status-behoudend hoort te propageren. Dekt alle gevallen af, náást
 * [naApiFout], waarmee de cache→transport-kennis op één plek belegd blijft; een nieuw
 * [SessiecacheException]-geval breekt ook hier de build. Het schrijfpad gebruikt dit om te beslissen of het na een
 * geslaagde magazijn-write de cache compenseert (invalidate + 502) of de status doorlaat —
 * zonder daarvoor een wegwerp-[WebApplicationException] te bouwen of statuscode-ranges te
 * reverse-engineeren.
 */
internal fun SessiecacheException.isStoring(): Boolean = when (this) {
    is SessiecacheException.OphalenMislukt,
    is SessiecacheException.Onbereikbaar,
    is SessiecacheException.Onleesbaar,
    -> true

    is SessiecacheException.NogNietGevuld,
    is SessiecacheException.OphalenBezig,
    is SessiecacheException.OngeldigeInvoer,
    is SessiecacheException.GeenLijstInCache,
    is SessiecacheException.BerichtVerwijderd,
    is SessiecacheException.SessieOngeldig,
    is SessiecacheException.TeVeelSessies,
    -> false
}

/**
 * Enige plek waar de gesloten [SessiecacheException]-hiërarchie naar een HTTP-status
 * wordt vertaald. De `when` dekt alle gevallen zónder `else`: een nieuw foutscenario in de
 * cache-library breekt hier de build i.p.v. stil verkeerd bij de gebruiker te landen.
 *
 * Bewust géén 502-mapping hier: deze functie levert puur de status die per cache-foutgeval
 * hoort. Het lees-pad geeft die status rechtstreeks door ([leesUitCache]); het aanmeld-pad is
 * status-behoudend. De 502-politiek van [mapUpstreamFout] geldt voor fouten die niet uit deze
 * classificatie komen.
 */
internal fun SessiecacheException.naApiFout(): WebApplicationException = when (this) {
    is SessiecacheException.NogNietGevuld -> cacheFout(Foutcode.NOG_NIET_OPGEHAALD, Response.Status.CONFLICT)
    is SessiecacheException.OphalenBezig -> cacheFout(Foutcode.OPHALEN_BEZIG, Response.Status.CONFLICT)
    // Een mislukte ophaalronde is geen defect maar een toestand: het ophalen strandde (bv. de
    // voorkeurenbron gaf een serverfout) en opnieuw ophalen is de weg vooruit. 503 zegt dat,
    // en het is dezelfde status die `_ophalen` in precies deze situatie al geeft; 500 zou de
    // client naar een bug bij ons wijzen.
    is SessiecacheException.OphalenMislukt -> tijdelijkNietBeschikbaar(Foutcode.OPHALEN_MISLUKT, message, this)
    is SessiecacheException.Onbereikbaar -> tijdelijkNietBeschikbaar(Foutcode.TIJDELIJK_NIET_BESCHIKBAAR, message, this)
    is SessiecacheException.Onleesbaar -> cacheFout(Foutcode.INTERNE_FOUT, Response.Status.INTERNAL_SERVER_ERROR)
    is SessiecacheException.OngeldigeInvoer -> cacheFout(Foutcode.ONGELDIG_VERZOEK, Response.Status.BAD_REQUEST)
    is SessiecacheException.GeenLijstInCache -> cacheFout(Foutcode.GEEN_LIJST_IN_CACHE, Response.Status.NOT_FOUND)
    // 410 en niet 404: een afnemer die alleen naar de status kijkt, weet dan al dat dit bericht
    // bestond en weg is. De cache honoreert de tombstone alleen voor de eigenaar, dus dit
    // antwoord verraadt niets over het bericht van een ander.
    is SessiecacheException.BerichtVerwijderd -> cacheFout(Foutcode.BERICHT_VERWIJDERD, Response.Status.GONE)
    is SessiecacheException.SessieOngeldig -> cacheFout(Foutcode.SESSIE_ONGELDIG, Response.Status.UNAUTHORIZED)
    // 429 en geen 409: de grens is een tijdelijke toestand die verdwijnt zodra een andere sessie
    // eindigt of verloopt. Retry-After zegt wanneer dat op zijn laatst is, zodat een generieke
    // client die op een 429 opnieuw probeert, niet blijft hameren.
    is SessiecacheException.TeVeelSessies -> FbsFoutException(
        Foutcode.TE_VEEL_SESSIES,
        Response.Status.TOO_MANY_REQUESTS,
        message.orEmpty(),
        this,
        retryAfterSeconden = retryAfterSeconden(vrijOver),
    )
}

/** Naar boven afgerond en minstens 1: een `Retry-After: 0` nodigt uit tot direct opnieuw proberen. */
internal fun retryAfterSeconden(wachttijd: Duration): Int {
    val seconden = wachttijd.plusNanos(NANOS_PER_SECONDE - 1).seconds

    return seconden.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
}

private const val NANOS_PER_SECONDE = 1_000_000_000L

/** Cache-fout met kenmerk; de message van de cache blijft het detail. */
private fun SessiecacheException.cacheFout(foutcode: Foutcode, status: Response.Status) =
    FbsFoutException(foutcode, status, message.orEmpty(), this)

/**
 * Een 503 waar opnieuw proberen zin heeft, met dezelfde `Retry-After` als de profiel-mapper op
 * zijn retry-bare 503 zet. Zonder die header staat de aanwijzing alleen in proza en moet een
 * client zelf een interval verzinnen.
 */
private fun tijdelijkNietBeschikbaar(foutcode: Foutcode, message: String?, oorzaak: SessiecacheException) =
    FbsFoutException(
        foutcode,
        Response.Status.SERVICE_UNAVAILABLE,
        message.orEmpty(),
        oorzaak,
        retryAfterSeconden = RETRY_AFTER_SECONDEN,
    )

/** Gelijk aan wat de profiel-mapper hanteert; één waarde zodat clients niet per endpoint hoeven te leren wachten. */
private const val RETRY_AFTER_SECONDEN = 30

/**
 * Lees-pad-grens voor cache-facade-calls. De cache classificeert zijn eigen uitkomst al
 * precies ([SessiecacheException]); die status gaat daarom rechtstreeks naar de client via
 * [naApiFout] en wordt níét nog eens door de upstream-politiek gehaald. Dat laatste maakte
 * er eerder een 502 van, waarmee "de vorige ophaalronde is mislukt, haal opnieuw op" voor de
 * client niet meer te onderscheiden was van een infrastructuurstoring — precies het signaal
 * dat hij nodig heeft om te weten wat hem te doen staat.
 *
 * [mapUpstreamFout] blijft eromheen staan voor fouten die niet uit de cache-classificatie
 * komen: een transport-fout of een onverwachte upstream-status verdient nog steeds een 502.
 *
 * De lees-facademethoden (`lijst`/`zoek`/`bericht`) produceren storing-fouten, de 409-gating
 * ([SessiecacheException.NogNietGevuld]/[SessiecacheException.OphalenBezig]) en — alleen op
 * `bericht` — de 410 van [SessiecacheException.BerichtVerwijderd]. De 400/404-gevallen
 * ([SessiecacheException.OngeldigeInvoer]/[SessiecacheException.GeenLijstInCache]) ontstaan
 * uitsluitend op de schrijfpaden en bereiken deze grens dus niet.
 */
internal inline fun <T> leesUitCache(log: Logger, context: String, block: () -> T): T =
    try {
        mapUpstreamFout(log, context, block)
    } catch (e: SessiecacheException) {
        throw logEnVertaal(log, context, e)
    }

/**
 * Logt de cache-uitkomst en levert de bijbehorende fout. Eén plek, zodat de vertaling maar één
 * keer gebeurt en het logniveau bij de uitkomst past: de 409-gating is het normale verloop — een
 * client die leest vóór of tijdens het ophalen krijgt hem standaard — en die op
 * waarschuwingsniveau loggen zou het signaal verwateren dat voor de echte storingen bedoeld is.
 */
internal fun logEnVertaal(log: Logger, context: String, e: SessiecacheException): WebApplicationException {
    val fout = e.naApiFout()

    if (e.isStoring()) {
        log.warnf("%s: cache-uitkomst %s → status %d", context, e.javaClass.simpleName, fout.response.status)
    } else {
        log.debugf("%s: cache-uitkomst %s → status %d", context, e.javaClass.simpleName, fout.response.status)
    }

    return fout
}
