package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder
import io.quarkus.runtime.Startup
import io.quarkus.tls.TlsConfiguration
import io.quarkus.tls.TlsConfigurationRegistry
import jakarta.enterprise.context.ApplicationScoped
import jakarta.ws.rs.core.Response
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.fsc.FscOutwayHeadersFilter
import nl.rijksoverheid.moz.fbs.common.fsc.OutwayTls
import nl.rijksoverheid.moz.fbs.common.sluitBijStilstand
import nl.rijksoverheid.moz.fbs.common.stilstandgrens
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijninschrijving
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import org.jboss.logging.Logger
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Bouwt en cachet [MagazijnClient]-instances per `magazijnId`. De sessiecache
 * levert bij elk bericht het bron-magazijn als `magazijnId` (= afzender-OIN);
 * deze router zoekt de bijbehorende inschrijving op in het [Magazijnregister]
 * en levert een REST-client naar dat endpoint.
 *
 * Onbekende of niet-OIN-vormige `magazijnId` → 502 Bad Gateway: de
 * uitvraag-service "weet" niet meer welke magazijnen er zijn dan het register
 * zegt, dus is een mismatch tussen sessiecache-data en register een
 * infrastructuur-probleem dat naar buiten geen 500 verdient (we kennen het
 * probleem, maar de upstream-topologie klopt niet).
 *
 * Fail-fast bij boot op het register (leeg, ongeldige OIN-key of URL) is belegd in
 * de register-library zelf; deze router controleert alleen zijn eigen read-timeout.
 */
@Startup
@ApplicationScoped
class MagazijnRouter(
    private val register: Magazijnregister,
    private val config: MagazijnRouterConfig,
    private val tlsRegistry: TlsConfigurationRegistry,
    private val bijlageConfig: BijlageConfig,
) {

    // Hier en niet pas bij het bouwen van een client: een onbruikbare instelling hoort de start tegen te houden.
    private val stilstandMs = stilstandgrens(config.readTimeout().toMillis(), "magazijn-router.read-timeout")

    private val clients = ConcurrentHashMap<String, MagazijnClient>()

    private val bijlageClients = ConcurrentHashMap<String, MagazijnClient>()

    fun forMagazijn(magazijnId: String): MagazijnClient =
        clients.computeIfAbsent(magazijnId) { id -> bouw(id, voorBijlagen = false) }

    /**
     * Een eigen client, en daarmee een eigen connection pool, voor bijlage-downloads. Een gestreamde
     * bijlage houdt zijn connection vast zolang de afnemer leest; in een gedeelde pool zouden trage
     * downloads het openen, bijwerken en verwijderen van berichten bij dat magazijn verdringen.
     *
     * Met [BijlageConfig.maxStilstand] als grens op stilstand en niet twee keer de read-timeout: een
     * download ligt ook stil als de afnemer even niet leest.
     */
    fun voorBijlagen(magazijnId: String): MagazijnClient =
        bijlageClients.computeIfAbsent(magazijnId) { id -> bouw(id, voorBijlagen = true) }

    private fun bouw(id: String, voorBijlagen: Boolean): MagazijnClient {
        val inschrijving = inschrijvingVoor(id)

        // Builder-fouten (RestClientDefinitionException e.d.) zijn een config-/
        // topologie-probleem, geen bug in deze service. Zonder deze wrap ontsnapt
        // de raw exception langs mapUpstreamFout naar een 500 die on-call ten
        // onrechte de uitvraag-service in stuurt; map daarom expliciet → 502.
        // Catch op Exception (niet Throwable): Error-types (OutOfMemoryError,
        // LinkageError) moeten omhoog propageren naar het JVM-vangnet, niet als
        // upstream-storing gemaskeerd worden.
        try {
            val builder = QuarkusRestClientBuilder.newBuilder()
                .baseUri(inschrijving.url)
                .connectTimeout(config.connectTimeout().toMillis(), TimeUnit.MILLISECONDS)
                .readTimeout(config.readTimeout().toMillis(), TimeUnit.MILLISECONDS)

            fscFilterVoor(inschrijving)?.let { builder.register(it) }
            outwayTlsConfiguratie(inschrijving)?.let { builder.tlsConfiguration(it) }

            val grensMs = if (voorBijlagen) Math.toIntExact(bijlageConfig.maxStilstand().toMillis()) else stilstandMs

            builder.httpClientOptionsCustomizer { it.sluitBijStilstand(grensMs) }

            return builder.build(MagazijnClient::class.java)
        } catch (e: Exception) {
            log.errorf(e, "Magazijn-routering: kon REST-client niet bouwen voor magazijnId=%s url=%s", id, inschrijving.url)

            throw upstreamBadGateway("magazijn-client-configuratie ongeldig voor '$id'", e)
        }
    }

    private fun inschrijvingVoor(id: String): Magazijninschrijving {
        // magazijnId == afzender-OIN (register-conventie). Specifiek
        // IllegalArgumentException: validatiefout uit de Oin-constructor; een Error
        // moet doorvloeien naar het JVM-vangnet.
        val oin = try {
            Oin(id)
        } catch (ex: IllegalArgumentException) {
            log.errorf(ex, "Magazijn-routering: magazijnId=%s is geen geldige OIN", id)

            // Configuratie-kenmerk en niet `keten-fout`: opnieuw proberen lost dit nooit op, en de
            // uitleg bij `keten-fout` nodigt daar wel toe uit.
            throw FbsFoutException(
                Foutcode.CONFIGURATIE_MISMATCH,
                Response.Status.BAD_GATEWAY,
                "ongeldige magazijnId '$id'; magazijn-ids zijn afzender-OINs uit het magazijnregister",
                ex,
            )
        }

        return register.voorOin(oin) ?: run {
            log.errorf("Magazijn-routering: onbekend magazijnId=%s, bekende ids=%s", id, register.alle().map { it.oin.waarde })

            throw FbsFoutException(
                Foutcode.CONFIGURATIE_MISMATCH,
                Response.Status.BAD_GATEWAY,
                "onbekende magazijnId '$id'; controleer de magazijnen-config van het magazijnregister",
            )
        }
    }

    /**
     * Het trust anchor voor dit magazijn, of `null` wanneer het niet van toepassing is.
     *
     * Alleen een inschrijving mét grant-hash loopt door de outway en heeft dus de interne PKI
     * van de peer als tegenpartij; een magazijn dat rechtstreeks wordt aangeroepen presenteert
     * een publiek certificaat en zou tegen dat anchor juist stukvallen — een named
     * TLS-configuratie vervangt de JVM-default trust-store en vult die niet aan. Dezelfde
     * discriminator als [fscFilterVoor], zodat beide beslissingen op dezelfde vlag rusten.
     *
     * Losgetrokken van [bouw] zodat de keuze testbaar is zonder de REST-client-builder.
     */
    internal fun outwayTlsConfiguratie(inschrijving: Magazijninschrijving): TlsConfiguration? =
        inschrijving.grantHash?.let { tlsRegistry.get(OutwayTls.CONFIG_NAAM).orElse(null) }

    companion object {
        private val log: Logger = Logger.getLogger(MagazijnRouter::class.java)

        // Losgetrokken van bouw() zodat de registratie-beslissing unit-testbaar is
        // zonder de REST-client-builder (die buiten CDI-context een proxy-klasse genereert).
        // Niet elk magazijn draait al achter een FSC-outway; grantHash blijft optioneel
        // totdat de volledige federatie is overgestapt.
        internal fun fscFilterVoor(inschrijving: Magazijninschrijving): FscOutwayHeadersFilter? =
            inschrijving.grantHash?.let { FscOutwayHeadersFilter(it) }
    }
}
