package nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever

import io.opentelemetry.context.Context as OtelContext
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.core.Context
import jakarta.ws.rs.core.HttpHeaders
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.HalBasis
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.api.AanleverApi
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.api.model.BerichtAanleverenRequest
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.api.model.BerichtLinks
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.api.model.BerichtResponse
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.api.model.Identificatienummer as IdentificatienummerDto
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.api.model.Link
import nl.rijksoverheid.moz.fbs.kern.identificatie.IdentificatienummerType
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht

/**
 * REST-resource voor de Aanlever API.
 *
 * **Geen eigen `@Path`**: de paden komen uit de gegenereerde [AanleverApi], de
 * `/api/v1`-prefix uit `quarkus.rest.path`. Een class-`@Path` hier zou botsen met
 * de pad-verdeling die de generator zelf over class- en methode-niveau maakt.
 *
 * **Inbound W3C `traceparent` wordt als parent geadopteerd** ([OtelContext.current]):
 * de keten loopt door zodat een aanlever-request cross-organisatie traceerbaar
 * blijft (Logboek Dataverwerkingen). Authenticatie en TLS-terminatie zitten aan de
 * clusterrand (mTLS PKIoverheid / OAuth, edge-gateway), dus de upstream is vertrouwd
 * en de inzage-entry voor LDV ligt daar — niet bij dit endpoint.
 */
@ApplicationScoped
class AanleverResource(
    private val aanlevering: Berichtaanlevering,
    private val halBasis: HalBasis,
    @param:Context private val httpHeaders: HttpHeaders,
) : AanleverApi {

    override fun leverBerichtAan(berichtAanleverenRequest: BerichtAanleverenRequest): BerichtResponse {
        val ontvanger = berichtAanleverenRequest.ontvanger
        val invoer = Aanleverinvoer(
            afzender = berichtAanleverenRequest.afzender,
            ontvangerType = IdentificatienummerType.valueOf(ontvanger.type.name),
            ontvangerWaarde = ontvanger.waarde,
            onderwerp = berichtAanleverenRequest.onderwerp,
            inhoud = berichtAanleverenRequest.inhoud,
            publicatietijdstip = berichtAanleverenRequest.publicatietijdstip,
            bijlagen = berichtAanleverenRequest.bijlagen.orEmpty().map { dto ->
                BijlageInvoer(naam = dto.naam, mimeType = dto.mimeType, content = dto.inhoud)
            },
        )

        return naarBerichtResponse(aanlevering.leverAan(invoer, herkomst()))
    }

    private fun herkomst(): Ketenherkomst? =
        httpHeaders.getHeaderString("traceparent")?.let { Ketenherkomst(httpHeaders.getHeaderString("traceparent-processor")) }

    private fun naarBerichtResponse(bericht: Bericht): BerichtResponse {
        val selfHref = halBasis.builder()
            .path("berichten")
            .path(bericht.berichtId.toString())
            .build().toString()

        return BerichtResponse().apply {
            berichtId = bericht.berichtId
            afzender = bericht.afzender.waarde
            ontvanger = IdentificatienummerDto().apply {
                type = IdentificatienummerDto.TypeEnum.valueOf(bericht.ontvanger.type.name)
                waarde = bericht.ontvanger.waarde
            }
            onderwerp = bericht.onderwerp
            tijdstipOntvangst = bericht.tijdstipOntvangst
            publicatietijdstip = bericht.publicatietijdstip
            links = BerichtLinks().apply {
                self = Link().apply { href = selfHref }
            }
        }
    }
}
