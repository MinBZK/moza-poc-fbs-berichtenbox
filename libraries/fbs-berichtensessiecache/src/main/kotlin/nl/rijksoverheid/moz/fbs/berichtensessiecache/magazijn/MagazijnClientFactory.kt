package nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn

import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder
import io.quarkus.runtime.StartupEvent
import io.quarkus.tls.TlsConfiguration
import io.quarkus.tls.TlsConfigurationRegistry
import jakarta.annotation.PostConstruct
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.common.fsc.FscOutwayHeadersFilter
import nl.rijksoverheid.moz.fbs.common.fsc.OutwayTls
import nl.rijksoverheid.moz.fbs.common.sluitBijStilstand
import nl.rijksoverheid.moz.fbs.common.stilstandgrens
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijninschrijving
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import java.util.concurrent.TimeUnit

/**
 * Eén ingeschreven magazijn zoals de aggregatie het nodig heeft: de client om het te bevragen en
 * de weergavenaam om in de voortgang en op elk bericht te zetten. Samen in één waarde zodat ze
 * niet per string-sleutel bij elkaar gezocht hoeven te worden en dus ook niet uiteen kunnen lopen.
 */
internal data class IngeschrevenMagazijn(val client: MagazijnClient, val naam: String)

@ApplicationScoped
internal class MagazijnClientFactory(
    private val register: Magazijnregister,
    // Connect/read-timeout op de magazijn-client: zonder read-timeout blokkeert een hangend
    // magazijn de socket onbegrensd (de Mutiny `ifNoItem` faalt de Uni maar interrupt de
    // geblokkeerde call niet). De invariant read-timeout > query-timeout wordt afgedwongen in
    // BerichtensessiecacheService.valideerTimeouts(); rationale + tuning in application.properties.
    // Eigen prefix (niet `magazijnen.`): SmallRye weigert losse properties onder een
    // @ConfigMapping-prefix (SRCFG00050).
    @param:ConfigProperty(name = "magazijn-client.connect-timeout-ms", defaultValue = "2000")
    private val connectTimeoutMs: Long,
    @param:ConfigProperty(name = READ_TIMEOUT_MS_PROPERTY, defaultValue = READ_TIMEOUT_MS_DEFAULT)
    private val readTimeoutMs: Long,
    private val tlsRegistry: TlsConfigurationRegistry,
) {
    private val log = Logger.getLogger(MagazijnClientFactory::class.java)
    private lateinit var cachedMagazijnen: Map<String, IngeschrevenMagazijn>

    // Afgeleid bij init, niet per aanroep: `getAllClients` draait per ophaalronde.
    private lateinit var cachedClients: Map<String, MagazijnClient>

    /**
     * Dwingt bean-instantiatie — en daarmee [init] met zijn validatie — af bij het opstarten.
     * Zonder deze observer maakt ArC de bean pas aan bij het eerste gebruik, en dan komt een
     * ongeldige timeout pas bij de eerste ophaalronde aan het licht: de pod start, readiness
     * wordt groen, de rollout slaagt, en daarna faalt élke ophaal-request. Zelfde patroon als
     * `ConfigMagazijnregister`.
     */
    fun onStartup(@Observes event: StartupEvent) = Unit

    @PostConstruct
    fun init() {
        valideerTimeouts()

        // Het register valideert zelf fail-fast bij boot (OIN-keys, URL-geldigheid, TLS,
        // leeg register); hier resteert het bouwen van een REST-client per inschrijving.
        // magazijnId == oin.waarde — de identiteitsconventie uit het register.
        val inschrijvingen = register.alle()

        // Client en naam in één map: twee parallelle maps kunnen uiteenlopen, en een magazijn
        // zonder naam zou dan pas midden in een ophaalronde aan het licht komen.
        cachedMagazijnen = inschrijvingen.associate {
            it.oin.waarde to IngeschrevenMagazijn(createClient(it), it.naam)
        }
        cachedClients = cachedMagazijnen.mapValues { (_, magazijn) -> magazijn.client }

        log.infof("Geconfigureerde magazijnen: %s", cachedMagazijnen.keys)
    }

    /**
     * Een timeout van 0 of lager schakelt de bescherming stil uit in plaats van hem korter te
     * zetten: de REST-client leest 0 als "onbegrensd wachten". Een hangend magazijn houdt dan
     * een socket en een worker-thread vast tot de andere kant iets doet. De read-timeout wordt
     * daarnaast in [nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten.BerichtensessiecacheService]
     * tegen de query-timeout gekruisvalideerd; die check dekt de ondergrens niet. Voor de read-timeout geldt ook een
     * bovengrens, zie [stilstandgrens].
     */
    internal fun valideerTimeouts() {
        require(connectTimeoutMs > 0) {
            "magazijn-client.connect-timeout-ms ($connectTimeoutMs) moet groter zijn dan 0; " +
                "0 of lager betekent onbegrensd wachten op een verbinding"
        }

        stilstandgrens(readTimeoutMs, READ_TIMEOUT_MS_PROPERTY)
    }

    fun getAllClients(): Map<String, MagazijnClient> = cachedClients

    /** Alle ingeschreven magazijnen, elk met de client én de weergavenaam uit het register. */
    fun getAllMagazijnen(): Map<String, IngeschrevenMagazijn> = cachedMagazijnen

    /**
     * Magazijn-set voor een opted-in afzender-OIN. Door de 1:1-koppeling OIN↔magazijn
     * is dit een register-lookup: bekend → singleton-set met de OIN-waarde als
     * magazijn-id, onbekend (drift) → lege set.
     */
    fun magazijnenVoorAfzender(oin: Oin): Set<String> =
        if (register.voorOin(oin) != null) setOf(oin.waarde) else emptySet()

    // `protected open` zodat unit-tests een subclass kunnen maken die niet de Quarkus-CDI
    // REST-client-builder triggert (die buiten @QuarkusTest ArC-context faalt).
    protected open fun createClient(inschrijving: Magazijninschrijving): MagazijnClient {
        val builder = QuarkusRestClientBuilder.newBuilder()
            .baseUri(inschrijving.url)
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS)
            .httpClientOptionsCustomizer { it.sluitBijStilstand(stilstandgrens(readTimeoutMs, READ_TIMEOUT_MS_PROPERTY)) }

        fscFilterVoor(inschrijving)?.let { builder.register(it) }
        outwayTlsConfiguratie(inschrijving)?.let { builder.tlsConfiguration(it) }

        return builder.build(MagazijnClient::class.java)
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
     * Losgetrokken van [createClient] zodat de keuze testbaar is zonder de REST-client-builder.
     */
    internal fun outwayTlsConfiguratie(inschrijving: Magazijninschrijving): TlsConfiguration? =
        inschrijving.grantHash?.let { tlsRegistry.get(OutwayTls.CONFIG_NAAM).orElse(null) }

    companion object {
        // Gedeeld met BerichtensessiecacheService.valideerTimeouts(), dat read > query
        // kruisvalideert. Eén bron voor sleutel + default zodat de gevalideerde waarde niet
        // kan afwijken van de waarde die deze factory daadwerkelijk op de socket toepast.
        const val READ_TIMEOUT_MS_PROPERTY = "magazijn-client.read-timeout-ms"
        const val READ_TIMEOUT_MS_DEFAULT = "12000"

        // Losgetrokken van createClient() zodat de registratie-beslissing unit-testbaar is
        // zonder de Quarkus-REST-client-builder (die buiten @QuarkusTest ArC-context faalt).
        // Niet elk magazijn draait al achter een FSC-outway; grantHash blijft optioneel
        // totdat de volledige federatie is overgestapt.
        internal fun fscFilterVoor(inschrijving: Magazijninschrijving): FscOutwayHeadersFilter? =
            inschrijving.grantHash?.let { FscOutwayHeadersFilter(it) }
    }
}
