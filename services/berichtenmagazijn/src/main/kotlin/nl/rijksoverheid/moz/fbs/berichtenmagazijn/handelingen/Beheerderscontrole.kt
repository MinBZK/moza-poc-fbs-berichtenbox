package nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen

import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.jboss.logging.Logger
import org.jose4j.http.Get
import org.jose4j.jwa.AlgorithmConstraints
import org.jose4j.jwk.HttpsJwks
import org.jose4j.jws.AlgorithmIdentifiers
import org.jose4j.jwt.JwtClaims
import org.jose4j.jwt.consumer.InvalidJwtException
import org.jose4j.jwt.consumer.JwtConsumer
import org.jose4j.jwt.consumer.JwtConsumerBuilder
import org.jose4j.keys.resolvers.HttpsJwksVerificationKeyResolver
import java.net.URI
import java.util.Optional

/** De rollen van het magazijnportaal, zonder het voorvoegsel met de OIN van het magazijn. */
enum class Beheerrol(val naam: String) {
    MEEKIJKER("meekijker"),
    BEHEERDER("beheerder"),
    LOGBOEKINZAGE("logboekinzage"),
}

/**
 * Een beheerder van wie het magazijn zelf vaststelde wie het is; alleen [Beheerderscontrole] maakt er een.
 * [sub] is het pseudoniem bij de identity provider, geen naam of e-mailadres.
 */
class Beheerder internal constructor(val sub: String, val rollen: Set<Beheerrol>)

/**
 * Stelt vast welke beheerder achter een verzoek van het portaal zit. Het portaal geeft diens token door, en
 * het magazijn controleert dat zelf: anders zou alles wat het token van het portaal heeft, een willekeurige
 * beheerder kunnen opgeven.
 *
 * Het token hoort bij de client van dit portaal (`azp`), en telt alleen met een rol voor dit magazijn.
 * Zonder instellingen is niemand vast te stellen, en weigert de API alles wat een beheerder vraagt.
 */
@ApplicationScoped
class Beheerderscontrole(
    @ConfigProperty(name = "fbs.beheerportaal.oidc.issuer") issuer: Optional<String>,
    @ConfigProperty(name = "fbs.beheerportaal.oidc.client-id") clientId: Optional<String>,
    @ConfigProperty(name = "fbs.beheerportaal.oidc.jwks-url") jwksUrl: Optional<String>,
    @ConfigProperty(name = "magazijn.publicatie.organisatie.oin") oin: String,
    @param:ConfigProperty(name = "quarkus.profile") private val profiel: String,
) {

    private val log = Logger.getLogger(Beheerderscontrole::class.java)

    private val issuer = issuer.map(String::trim).orElse("")

    private val clientId = clientId.map(String::trim).orElse("")

    private val jwks = jwksUrl.map(String::trim).filter(String::isNotEmpty).orElse("${this.issuer.trimEnd('/')}/protocol/openid-connect/certs")

    private val rolvoorvoegsel = "magazijn-$oin-"

    val ingericht: Boolean = this.issuer.isNotEmpty() && this.clientId.isNotEmpty()

    private val lezer: JwtConsumer by lazy(::maakLezer)

    fun controleer(@Observes start: StartupEvent) {
        require(issuer.isEmpty() == clientId.isEmpty()) {
            "BEHEERPORTAAL_OIDC_ISSUER en BEHEERPORTAAL_OIDC_CLIENT_ID horen bij elkaar: zet ze allebei, of geen van beide"
        }

        if (!ingericht) {
            log.infof("%s: geen BEHEERPORTAAL_OIDC_ISSUER; het magazijn kan niet vaststellen welke beheerder iets vraagt", NIET_INGERICHT)

            return
        }

        val adres = runCatching { URI(jwks) }.getOrNull()
        val schemas = if (profiel in BeheerpoortToegang.PROFIELEN_ZONDER_TOKEN) setOf("https", "http") else setOf("https")

        // Wie de sleutels kan vervangen, kan zich als elke beheerder voordoen.
        require(adres?.scheme?.lowercase() in schemas && !adres?.host.isNullOrEmpty()) {
            "De sleutels van de identity provider komen niet van een https-adres; controleer BEHEERPORTAAL_OIDC_ISSUER en BEHEERPORTAAL_OIDC_JWKS_URL"
        }
    }

    /** De beheerder achter dit token, of `null` als die niet vast te stellen is. De log noemt de reden, nooit het token. */
    fun stelVast(token: String?): Beheerder? {
        if (!ingericht || token.isNullOrBlank()) return geweigerd("geen token, of het magazijn is niet ingericht")

        val claims = try {
            lezer.processToClaims(token)
        } catch (@Suppress("SwallowedException") e: InvalidJwtException) {
            // De melding van jose4j citeert het token, met naam en e-mail.
            val oorzaak = generateSequence<Throwable>(e) { it.cause }.last().javaClass.simpleName

            return geweigerd("foutcodes ${e.errorDetails.map { it.errorCode }}, oorzaak $oorzaak")
        }

        val sub = claims.subject

        return when {
            claims.getClaimValueAsString("azp") != clientId -> geweigerd("uitgegeven aan een andere client")
            !SUB.matches(sub) -> geweigerd("sub heeft een onbekende vorm")
            else -> Beheerder(sub, rollen(claims))
        }
    }

    private fun rollen(claims: JwtClaims): Set<Beheerrol> {
        val gelezen = (claims.getClaimValue("realm_access") as? Map<*, *>)?.get("roles") as? Collection<*>
        val eigen = gelezen.orEmpty().filterIsInstance<String>().filter { it.startsWith(rolvoorvoegsel) }.map { it.removePrefix(rolvoorvoegsel) }

        return Beheerrol.entries.filter { it.naam in eigen }.toSet()
    }

    private fun geweigerd(reden: String): Beheerder? {
        log.warnf("Beheerder niet vastgesteld: %s", reden)

        return null
    }

    private fun maakLezer(): JwtConsumer {
        val http = Get().apply {
            setConnectTimeout(WACHTTIJD)
            setReadTimeout(WACHTTIJD)
        }
        val sleutels = HttpsJwks(jwks).apply { setSimpleHttpGet(http) }

        return JwtConsumerBuilder()
            .setVerificationKeyResolver(HttpsJwksVerificationKeyResolver(sleutels))
            .setJwsAlgorithmConstraints(AlgorithmConstraints(AlgorithmConstraints.ConstraintType.PERMIT, *ALGORITMEN))
            .setExpectedIssuer(issuer)
            .setRequireExpirationTime()
            .setRequireSubject()
            .setAllowedClockSkewInSeconds(KLOKVERSCHIL)
            // Keycloak zet de client van een access token in `azp`, niet in `aud`; die toets staat hierboven.
            .setSkipDefaultAudienceValidation()
            .build()
    }

    companion object {
        /** Greppable marker voor alert-routing; de operator-handleiding noemt de waarde, dus wijzig ze samen. */
        const val NIET_INGERICHT = "BEHEERDER_NIET_VAST_TE_STELLEN"

        private const val WACHTTIJD = 2000

        private const val KLOKVERSCHIL = 30

        /** Zonder `@`: een identity provider die e-mailadressen als `sub` geeft, hoort hier niet. */
        private val SUB = Regex("[A-Za-z0-9._:|-]{1,64}")

        private val ALGORITMEN = arrayOf(
            AlgorithmIdentifiers.RSA_USING_SHA256,
            AlgorithmIdentifiers.RSA_PSS_USING_SHA256,
            AlgorithmIdentifiers.ECDSA_USING_P256_CURVE_AND_SHA256,
        )
    }
}
