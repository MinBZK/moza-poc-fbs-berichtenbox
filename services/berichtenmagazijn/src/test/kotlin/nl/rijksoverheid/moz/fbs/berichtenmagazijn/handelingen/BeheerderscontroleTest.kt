package nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen

import io.quarkus.runtime.StartupEvent
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.jose4j.jwk.RsaJwkGenerator
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.Optional

class BeheerderscontroleTest {

    private fun controle(
        issuer: String? = keycloak.issuer,
        client: String? = NagebootsteKeycloak.CLIENT,
        jwks: String? = null,
        profiel: String = "test",
    ) = Beheerderscontrole(Optional.ofNullable(issuer), Optional.ofNullable(client), Optional.ofNullable(jwks), NagebootsteKeycloak.OIN, profiel)

    @Test
    fun `een token van dit portaal geeft het pseudoniem en de rollen bij dit magazijn`() {
        val rollen = arrayOf("magazijn-${NagebootsteKeycloak.OIN}-beheerder", "magazijn-00000001823288444000-logboekinzage", "stelsel-meekijker", "beheerder")
        val beheerder = checkNotNull(controle().stelVast(keycloak.token(*rollen)))

        assertEquals(NagebootsteKeycloak.SUB, beheerder.sub)
        assertEquals(setOf(Beheerrol.BEHEERDER), beheerder.rollen)
    }

    @Test
    fun `zonder rollen is de beheerder bekend, maar mag die niets`() {
        assertEquals(emptySet<Beheerrol>(), controle().stelVast(keycloak.token())?.rollen)
        assertEquals(emptySet<Beheerrol>(), controle().stelVast(keycloak.token { unsetClaim("realm_access") })?.rollen)
    }

    @Test
    fun `meer rollen komen allemaal door`() {
        val alle = Beheerrol.entries.map { "magazijn-${NagebootsteKeycloak.OIN}-${it.naam}" }.toTypedArray()

        assertEquals(Beheerrol.entries.toSet(), controle().stelVast(keycloak.token(*alle))?.rollen)
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", " ", "geen-token", "a.b.c"])
    fun `zonder leesbaar token is er niemand vast te stellen`(token: String?) {
        assertNull(controle().stelVast(token))
    }

    @Test
    fun `een token dat niet klopt, wijst niemand aan`() {
        val andereSleutel = RsaJwkGenerator.generateJwk(2048).apply { keyId = "een" }
        val onbekendeSleutel = RsaJwkGenerator.generateJwk(2048).apply { keyId = "twee" }

        val tokens = mapOf(
            "andere issuer" to keycloak.token { issuer = "https://elders.example" },
            "andere client" to keycloak.token { setClaim("azp", "ander-portaal") },
            "geen client" to keycloak.token { unsetClaim("azp") },
            "verlopen" to keycloak.token { setExpirationTimeMinutesInTheFuture(-5f) },
            "zonder einde" to keycloak.token { unsetClaim("exp") },
            "zonder sub" to keycloak.token { unsetClaim("sub") },
            "e-mail als sub" to keycloak.token { subject = "alice@example.org" },
            "te lange sub" to keycloak.token { subject = "a".repeat(65) },
            "vreemde tekens in sub" to keycloak.token { subject = "a\nb" },
            "vervalst" to keycloak.token(tekenaar = andereSleutel),
            "onbekende sleutel" to keycloak.token(tekenaar = onbekendeSleutel),
            "zonder handtekening" to zonderHandtekening(),
        )

        for ((geval, token) in tokens) assertNull(controle().stelVast(token), geval)
    }

    private fun zonderHandtekening(): String {
        val kop = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"none"}""".toByteArray())

        return kop + "." + keycloak.token().split('.')[1] + "."
    }

    @Test
    fun `de langste sub die past, telt`() {
        assertNotNull(controle().stelVast(keycloak.token { subject = "a".repeat(64) }))
    }

    @Test
    fun `de log zegt waarom, zonder iets uit het token`() {
        val log = Logvanger().use { logvanger ->
            controle().stelVast(keycloak.token { setExpirationTimeMinutesInTheFuture(-5f) })
            controle().stelVast(keycloak.token { subject = "alice@example.org" })
            logvanger.tekst()
        }

        assertTrue("Beheerder niet vastgesteld" in log, log)

        for (geheim in listOf(NagebootsteKeycloak.NAAM, NagebootsteKeycloak.SUB, "alice@example.org", "eyJ")) assertFalse(geheim in log, geheim)
    }

    @Test
    fun `zonder de instellingen stelt het magazijn niemand vast, en zegt de start dat`() {
        val leeg = controle(issuer = null, client = " ")
        val log = Logvanger().use { logvanger ->
            leeg.controleer(StartupEvent())
            logvanger.tekst()
        }

        assertFalse(leeg.ingericht)
        assertTrue("BEHEERDER_NIET_VAST_TE_STELLEN" in log, log)
        assertNull(leeg.stelVast(keycloak.token()))
    }

    @Test
    fun `een halve inrichting start niet`() {
        assertThrows<IllegalArgumentException> { controle(client = null).controleer(StartupEvent()) }
        assertThrows<IllegalArgumentException> { controle(issuer = null).controleer(StartupEvent()) }
    }

    @ParameterizedTest
    @CsvSource(
        "http://keycloak/realms/fbs,,prod", "https://keycloak/realms/fbs,http://keycloak/certs,prod", "keycloak,,prod",
        "keycloak,,dev", "https://,,prod",
    )
    fun `sleutels van een onveilig adres houden de start tegen`(issuer: String, jwks: String?, profiel: String) {
        assertThrows<IllegalArgumentException> { controle(issuer, jwks = jwks, profiel = profiel).controleer(StartupEvent()) }
    }

    @ParameterizedTest
    @CsvSource("https://keycloak/realms/fbs,,prod", "http://keycloak/realms/fbs,https://intern/certs,prod", "http://localhost:8180/realms/fbs,,dev")
    fun `een veilig adres start`(issuer: String, jwks: String?, profiel: String) {
        assertDoesNotThrow { controle(issuer, jwks = jwks, profiel = profiel).controleer(StartupEvent()) }
    }

    @Test
    fun `de sleutels mogen op een ander adres staan dan de issuer`() {
        val elders = "https://publiek.example/realms/fbs"
        val controle = controle(issuer = elders, jwks = "${keycloak.issuer}/protocol/openid-connect/certs")

        assertNotNull(controle.stelVast(keycloak.token { issuer = elders }))
        assertNull(controle.stelVast(keycloak.token()))
    }

    private companion object {
        val keycloak = NagebootsteKeycloak()

        @JvmStatic
        @AfterAll
        fun stop() = keycloak.close()
    }
}
