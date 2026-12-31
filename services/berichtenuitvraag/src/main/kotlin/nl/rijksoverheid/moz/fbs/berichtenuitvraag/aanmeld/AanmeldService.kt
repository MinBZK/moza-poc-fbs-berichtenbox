package nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld

import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.WebApplicationException
import jakarta.ws.rs.core.Response
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekContext
import nl.rijksoverheid.moz.fbs.berichtensessiecache.Sessiecache
import nl.rijksoverheid.moz.fbs.berichtensessiecache.SessiecacheException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.Bericht
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld.AanmeldMeting.Verwerking
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld.AanmeldMeting.Weigering
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag.naApiFout
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import nl.rijksoverheid.moz.fbs.kern.identificatie.Identificatienummer
import nl.rijksoverheid.moz.fbs.kern.identificatie.IdentificatienummerType
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import org.jboss.logging.Logger

/**
 * Verwerkt een aangemeld gepubliceerd-bericht-event: parseert de CloudEvents-
 * envelope (NL GOV-profiel) naar een getypeerd [GepubliceerdBerichtEvent], bewaakt
 * idempotentie, leidt het bron-magazijn af uit de afzender en schrijft het bericht
 * in de sessiecache van de ontvanger.
 *
 * Alleen ontvangers met een opgehaalde lijst worden bijgewerkt; ontbreekt die, dan
 * is dat het normale geval (de meeste ontvangers zijn niet ingelogd) en wordt
 * het event geaccepteerd-maar-overgeslagen i.p.v. als fout teruggemeld — anders zou
 * de publicatie-stream zinloos blijven herafleveren.
 *
 * Foutmeldingen zijn bewust statisch: het event komt van een externe organisatie,
 * dus event-waarden interpoleren in een Problem-detail zou CRLF/JSON-injectie of
 * PII-lek toelaten.
 */
@ApplicationScoped
class AanmeldService(
    private val sessiecache: Sessiecache,
    private val deduplicatie: AanmeldDeduplicatie,
    private val afzenderIndex: AfzenderMagazijnIndex,
    private val logboekContext: LogboekContext,
    private val meting: AanmeldMeting,
) {

    private val log = Logger.getLogger(AanmeldService::class.java)

    fun verwerk(event: AangemeldCloudEvent) {
        // Vóór de controles, zodat ook een geweigerde aanmelding bij haar afzender telt.
        meting.afzender(event.data?.afzender)

        val gepubliceerd = parse(event)

        if (!deduplicatie.eerstgezien(gepubliceerd.magazijnId, gepubliceerd.eventId)) {
            log.debug("Aanmeld-event al eerder verwerkt; overgeslagen (idempotentie)")
            meting.geaccepteerd(Verwerking.DUBBEL)

            return
        }

        // Houd de idempotentie-marker alléén aan wanneer er ook echt een bericht is
        // geschreven. Geen opgehaalde lijst (de meeste events) en transiente fouten
        // schrijven niets; de marker dan vrijgeven voorkomt dat Redis volloopt met
        // markers voor no-ops en laat een latere her-aflevering opnieuw verwerken.
        // Best-effort: faalt het vrijgeven, log het (een structureel falende DEL zou
        // anders stil de keyspace laten groeien en her-afleveringen blokkeren); de
        // TTL ruimt de marker dan alsnog op.
        var geschreven = false

        try {
            geschreven = schrijf(gepubliceerd)
        } finally {
            if (!geschreven) {
                runCatching { deduplicatie.verwijder(gepubliceerd.magazijnId, gepubliceerd.eventId) }
                    .onFailure { log.warnf(it, "Vrijgeven idempotentie-marker faalde; TTL ruimt alsnog op") }
            }
        }
    }

    /** `true` als het bericht geschreven is; `false` bij geen opgehaalde lijst (no-op). */
    private fun schrijf(event: GepubliceerdBerichtEvent): Boolean {
        // AVG art. 30: leg de ontvanger als data-subject vast nu we daadwerkelijk
        // diens berichtgegevens verwerken (niet bij duplicaat/validatiefout).
        logboekContext.dataSubjectType = event.ontvanger.type.name
        logboekContext.dataSubjectId = event.ontvanger.waarde

        // De CloudEvent draagt geen bijlage-metadata; die volgen bij de volgende
        // volledige ophaling. Een aanmeld-entry heeft dus aantalBijlagen=0.
        val bericht = Bericht(
            berichtId = event.berichtId,
            afzender = event.afzender.waarde,
            afzenderNaam = event.afzenderNaam,
            ontvanger = event.ontvanger,
            onderwerp = event.onderwerp,
            publicatietijdstip = event.publicatietijdstip,
            magazijnId = event.magazijnId,
            aantalBijlagen = 0,
        )

        try {
            sessiecache.schrijfBericht(event.ontvanger, bericht)
            meting.geaccepteerd(Verwerking.BIJGESCHREVEN)

            return true
        } catch (ignored: SessiecacheException.GeenLijstInCache) {
            // Geen opgehaalde lijst is het normale geval (de meeste ontvangers zijn niet ingelogd):
            // geaccepteerd-maar-overgeslagen, geen fout. Bewust geen detail loggen.
            log.debug("Geen opgehaalde lijst voor ontvanger; aanmelding overgeslagen")
            meting.geaccepteerd(Verwerking.GEEN_LIJST)

            return false
        } catch (e: SessiecacheException) {
            if (e is SessiecacheException.OngeldigeInvoer) meting.geweigerd(Weigering.ONGELDIGE_GEGEVENS)

            // Overige cache-fouten (ongeldige invoer, opslag onbereikbaar, onleesbaar)
            // status-behoudend naar de webhook-caller: naApiFout reproduceert dezelfde
            // status (400/503/500) die de facade voorheen zelf gooide.
            throw e.naApiFout()
        }
    }

    /**
     * Parseert en valideert de ruwe envelope in één stap naar een getypeerd event.
     * Elke schending (ontbrekend verplicht veld, verkeerde envelope-waarde, ongeldig
     * OIN/identificatienummer, onbekende bron) levert een 400. Magazijn-afleiding zit
     * hier zodat een onbekende bron al vóór de idempotentie-claim afketst.
     */
    private fun parse(event: AangemeldCloudEvent): GepubliceerdBerichtEvent {
        vereis(!event.id.isNullOrBlank(), Weigering.ONGELDIGE_ENVELOP, "CloudEvent mist 'id'.")
        vereis(event.specversion == SPEC_VERSION, Weigering.ONGELDIGE_ENVELOP, "Niet-ondersteunde CloudEvents specversion.")
        vereis(event.source?.startsWith(NLD_NAMESPACE) == true, Weigering.ONGELDIGE_ENVELOP, "CloudEvent 'source' moet de urn:nld: namespace gebruiken.")
        vereis(event.type == EVENT_TYPE, Weigering.ONGELDIGE_ENVELOP, "Onverwacht CloudEvent-type.")

        val data = event.data ?: throw weiger(Weigering.ONGELDIGE_ENVELOP, "CloudEvent mist 'data'.")

        val berichtId = data.berichtId ?: throw weiger(Weigering.ONGELDIGE_GEGEVENS, "data.berichtId ontbreekt.")
        vereis(!data.afzender.isNullOrBlank(), Weigering.ONGELDIGE_GEGEVENS, "data.afzender ontbreekt.")
        val ontvangerDto = data.ontvanger ?: throw weiger(Weigering.ONGELDIGE_GEGEVENS, "data.ontvanger ontbreekt.")
        vereis(!data.onderwerp.isNullOrBlank(), Weigering.ONGELDIGE_GEGEVENS, "data.onderwerp ontbreekt.")
        val publicatietijdstip = data.publicatietijdstip ?: throw weiger(Weigering.ONGELDIGE_GEGEVENS, "data.publicatietijdstip ontbreekt.")

        val afzender = parseAfzender(data.afzender!!)
        val bron = afzenderIndex.magazijnVoor(afzender) ?: run {
            // De omringende 400's zijn payload-fouten van de aanleveraar; deze niet — hier deugt
            // het event en klopt ons register niet. Zonder logregel verdwijnt de geweigerde
            // aanmelding spoorloos terwijl de peer een 400 ziet die naar zíjn kant wijst.
            // OIN voluit: publiek organisatienummer, geen PII.
            log.errorf(
                "Aanmelding geweigerd: afzender-OIN '%s' staat niet in het magazijnregister — config-drift?",
                afzender.waarde,
            )

            throw weiger(Weigering.ONBEKENDE_AFZENDER, "Afzender hoort bij geen geconfigureerd magazijn.")
        }

        return GepubliceerdBerichtEvent(
            eventId = event.id!!,
            berichtId = berichtId,
            afzender = afzender,
            ontvanger = parseOntvanger(ontvangerDto),
            magazijnId = bron.oin.waarde,
            afzenderNaam = bron.naam,
            onderwerp = data.onderwerp!!,
            publicatietijdstip = publicatietijdstip,
        )
    }

    private fun parseAfzender(afzender: String): Oin {
        try {
            return Oin(afzender)
        } catch (e: DomainValidationException) {
            throw weiger(Weigering.ONGELDIGE_GEGEVENS, "Afzender is geen geldig OIN.", e)
        }
    }

    private fun parseOntvanger(ontvanger: AangemeldOntvanger): Identificatienummer {
        val type = IdentificatienummerType.entries.firstOrNull { it.name == ontvanger.type }
            ?: throw weiger(Weigering.ONGELDIGE_GEGEVENS, "Onbekend of ontbrekend identificatienummer-type voor ontvanger.")

        val waarde = ontvanger.waarde
        vereis(!waarde.isNullOrBlank(), Weigering.ONGELDIGE_GEGEVENS, "data.ontvanger.waarde ontbreekt.")

        try {
            return Identificatienummer.of(type, waarde!!)
        } catch (e: DomainValidationException) {
            throw weiger(Weigering.ONGELDIGE_GEGEVENS, "Ontvanger is geen geldig identificatienummer.", e)
        }
    }

    private fun vereis(voorwaarde: Boolean, reden: Weigering, melding: String) {
        if (!voorwaarde) throw weiger(reden, melding)
    }

    private fun weiger(reden: Weigering, melding: String, oorzaak: Throwable? = null): WebApplicationException {
        meting.geweigerd(reden)

        return WebApplicationException(melding, oorzaak, Response.Status.BAD_REQUEST)
    }

    companion object {
        const val SPEC_VERSION = "1.0"
        const val EVENT_TYPE = "nl.rijksoverheid.fbs.bericht.gepubliceerd"
        private const val NLD_NAMESPACE = "urn:nld:"
    }
}
