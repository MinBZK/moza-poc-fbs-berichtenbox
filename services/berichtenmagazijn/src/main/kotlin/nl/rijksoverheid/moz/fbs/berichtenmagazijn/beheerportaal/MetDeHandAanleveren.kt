package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.context.control.ActivateRequestContext
import jakarta.validation.ConstraintViolationException
import jakarta.validation.Validator
import jakarta.ws.rs.core.Response
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekContext
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.Aanleverinvoer
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.Berichtaanlevering
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.BijlageInvoer
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.model.AanleveringRequest
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerder
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerhandelingen
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Handelingsoort
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import nl.rijksoverheid.moz.fbs.kern.identificatie.IdentificatienummerType
import org.eclipse.microprofile.config.inject.ConfigProperty

/**
 * Levert namens een beheerder een bericht aan, langs dezelfde weg als de Aanlever API. De afzender is altijd
 * de eigen organisatie: het verzoek kent dat veld niet, en noemt het verzoek er toch een, dan telt die niet.
 */
@ApplicationScoped
class MetDeHandAanleveren(
    private val aanlevering: Berichtaanlevering,
    private val fouten: Aanleverfouten,
    private val handelingen: Beheerhandelingen,
    private val logboekContext: LogboekContext,
    private val json: ObjectMapper,
    private val validator: Validator,
    @param:ConfigProperty(name = "magazijn.publicatie.organisatie.oin") private val oin: String,
) {

    /** De beheerpoort heeft zelf geen request context; het logboek bewaart daar zijn gegevens in. */
    @ActivateRequestContext
    fun leverAan(beheerder: Beheerder, body: ByteArray): Bericht {
        val verzoek = lees(body)

        // Op de applicatiepoort zet een filter deze waarden. Sneuvelt de aanlevering vóór de controle van de
        // ontvanger, dan heeft de logregel zo toch een betrokkene.
        logboekContext.dataSubjectId = "unknown"
        logboekContext.dataSubjectType = "system"

        return handelingen.voerUit(beheerder, Handelingsoort.BERICHT_AANGELEVERD, { it.berichtId.toString() }) {
            aanlevering.leverAan(invoer(verzoek))
        }
    }

    /** Het antwoord bij een fout uit [leverAan]. */
    fun weigering(fout: Exception): Response = fouten.antwoord(fout)

    private fun lees(body: ByteArray): AanleveringRequest {
        // Jackson maakt van een JSON-`null` een null.
        val verzoek: AanleveringRequest = json.readValue(body, AanleveringRequest::class.java)
            ?: throw DomainValidationException("Het verzoek is leeg")

        val schendingen = validator.validate(verzoek)

        if (schendingen.isNotEmpty()) throw ConstraintViolationException(schendingen)

        // De bean-validatie ziet een `null` in de lijst niet.
        if (verzoek.bijlagen.orEmpty().any { it == null }) throw DomainValidationException("Een bijlage is leeg")

        return verzoek
    }

    private fun invoer(verzoek: AanleveringRequest) = Aanleverinvoer(
        afzender = oin,
        ontvangerType = IdentificatienummerType.valueOf(verzoek.ontvanger.type.name),
        ontvangerWaarde = verzoek.ontvanger.waarde,
        onderwerp = verzoek.onderwerp,
        inhoud = verzoek.inhoud,
        publicatietijdstip = verzoek.publicatietijdstip,
        bijlagen = verzoek.bijlagen.orEmpty().map { BijlageInvoer(naam = it.naam, mimeType = it.mimeType, content = it.inhoud) },
    )
}
