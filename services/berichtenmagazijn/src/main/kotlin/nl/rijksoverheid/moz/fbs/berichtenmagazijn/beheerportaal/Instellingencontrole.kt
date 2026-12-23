package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.DownstreamClient
import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang
import nl.rijksoverheid.moz.fbs.common.BeheerpoortTransport
import nl.rijksoverheid.moz.fbs.common.LdvEndpointValidator
import nl.rijksoverheid.moz.fbs.common.OutboundTlsValidator
import nl.rijksoverheid.moz.fbs.common.fsc.OutwayTlsValidator
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.util.Optional

/** Wat een instelling met de beveiliging doet. */
enum class Instellingsoort {
    /** Een beveiliging staat uit. */
    ONVEILIG,

    /** Er ontbreekt iets, waardoor een onderdeel dicht blijft. */
    ONVOLLEDIG,
}

/**
 * Een instelling die aandacht vraagt. [code] is het alert-token dat de dienst er bij de start voor
 * logt, zodat scherm, log en handleiding hetzelfde woord gebruiken; [instelling] is waar het zit.
 */
enum class Instellingmelding(val code: String, val soort: Instellingsoort, val instelling: String) {
    LOGBOEK_ZONDER_TLS(
        OutboundTlsValidator.TLS_DISABLED_ALERT_TOKEN,
        Instellingsoort.ONVEILIG,
        "FBS_LDV_UNSAFE_ALLOW_PLAINTEXT_ENDPOINT",
    ),
    OUTWAY_NIET_GECONTROLEERD(
        OutwayTlsValidator.ONGEVERIFIEERD_ALERT_TOKEN,
        Instellingsoort.ONVEILIG,
        "FBS_OUTWAY_UNSAFE_ALLOW_UNVERIFIED_TLS",
    ),
    BEHEERPOORT_ZONDER_TLS(BeheerpoortTransport.ONVERSLEUTELD, Instellingsoort.ONVEILIG, "FBS_BEHEERPOORT_TLS"),
    BESTEMMINGEN_NIET_GECONTROLEERD(DownstreamClient.VALIDATIE_UIT_ALERT_TOKEN, Instellingsoort.ONVEILIG, "QUARKUS_PROFILE"),
    MEETGEGEVENS_ZONDER_TOKEN(BeheerpoortToegang.TOKEN_ONTBREEKT, Instellingsoort.ONVOLLEDIG, "METRICS_AUTH_TOKEN"),
    EXTRA_TOKEN_TE_KORT(BeheerpoortToegang.TOKEN_TE_KORT, Instellingsoort.ONVOLLEDIG, "BEHEERPOORT_EXTRA_TOKEN"),
    PORTAAL_TOKEN_TE_KORT(BeheerpoortToegang.TOKEN_TE_KORT, Instellingsoort.ONVOLLEDIG, "BEHEERPORTAAL_TOKEN"),
    VOLGEND_TOKEN_TE_KORT(BeheerpoortToegang.TOKEN_TE_KORT, Instellingsoort.ONVOLLEDIG, "BEHEERPORTAAL_TOKEN_VOLGEND"),
}

/**
 * Welke meldingen nu gelden. De validators zeggen zelf of hun uitzondering actief is, zodat het
 * portaal nooit iets anders toont dan de dienst bij de start logde.
 */
@ApplicationScoped
class Instellingencontrole(
    private val logboek: LdvEndpointValidator,
    private val outway: OutwayTlsValidator,
    private val beheerportaal: BeheerportaalStart,
    private val bestemmingen: DownstreamClient,
    @ConfigProperty(name = "fbs.beheerpoort.token") token: Optional<String>,
    @ConfigProperty(name = "fbs.beheerpoort.extra-token") extraToken: Optional<String>,
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
) {

    private val platform = token.orElse(null)
    private val extra = extraToken.orElse(null)

    fun actief(): List<Instellingmelding> = Instellingmelding.entries.filter(::geldt)

    private fun geldt(melding: Instellingmelding): Boolean = when (melding) {
        Instellingmelding.LOGBOEK_ZONDER_TLS -> logboek.gaatOnversleuteld()
        Instellingmelding.OUTWAY_NIET_GECONTROLEERD -> outway.accepteertElkCertificaat()
        Instellingmelding.BEHEERPOORT_ZONDER_TLS -> beheerportaal.gaatOnversleuteld()
        Instellingmelding.BESTEMMINGEN_NIET_GECONTROLEERD -> bestemmingen.controleertGeenBestemmingen()
        Instellingmelding.MEETGEGEVENS_ZONDER_TOKEN -> meetgegevensDicht()
        Instellingmelding.EXTRA_TOKEN_TE_KORT -> BeheerpoortToegang.teKort(extra, profiel)
        Instellingmelding.PORTAAL_TOKEN_TE_KORT -> beheerportaal.tokenTeKort
        Instellingmelding.VOLGEND_TOKEN_TE_KORT -> beheerportaal.volgendTokenTeKort
    }

    // Een te kort extra token geldt niet, en opent de meetgegevens dus ook niet.
    private fun meetgegevensDicht(): Boolean =
        BeheerpoortToegang.dichtZonderToken(listOf(platform, extra.takeUnless { BeheerpoortToegang.teKort(it, profiel) }), profiel)
}
