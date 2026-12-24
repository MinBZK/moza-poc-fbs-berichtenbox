package nl.rijksoverheid.moz.fbs.common.profiel

import io.quarkus.runtime.StartupEvent
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Borgt fail-closed gedrag van de TLS-eis op de Profiel-Service-URL. Regressies
 * hier zouden BSN/RSIN/KVK over `http://` lekken in prod/staging/acceptatie: de
 * identificatie reist in de request-body, dus zonder TLS ligt ze open op het
 * netwerk (BIO 13.2.1).
 *
 * Spiegelt [nl.rijksoverheid.moz.fbs.common.LdvEndpointValidatorTest]; bewust
 * gespiegeld zodat een wijziging in één validator het andere niet stilzwijgend
 * regresseert.
 */
class ProfielServiceEndpointValidatorTest {

    @ParameterizedTest
    @ValueSource(longs = [0, -1, 1_073_741_824, Long.MAX_VALUE])
    fun `een read-timeout zonder bruikbare grens houdt de start tegen, met de naam van de instelling`(readTimeout: Long) {
        val ex = assertThrows<IllegalArgumentException> { valideerBijStart(readTimeout) }

        assertTrue("quarkus.rest-client.profiel-service.read-timeout" in ex.message!!, ex.message)
    }

    @ParameterizedTest
    @ValueSource(longs = [1, 5_000, 1_073_741_823])
    fun `een gewone read-timeout start`(readTimeout: Long) {
        assertDoesNotThrow { valideerBijStart(readTimeout) }
    }

    private fun valideerBijStart(readTimeout: Long) =
        ProfielServiceEndpointValidator("https://profiel.intern", "prod", readTimeout).onStartup(StartupEvent())

    @Test
    fun `dev-profiel laat http-endpoint toe`() {
        assertDoesNotThrow {
            ProfielServiceEndpointValidator.validate("dev", "http://localhost:8089")
        }
    }

    @Test
    fun `test-profiel laat http-endpoint toe`() {
        assertDoesNotThrow {
            ProfielServiceEndpointValidator.validate("test", "http://localhost:8089")
        }
    }

    @Test
    fun `prod-profiel met http-endpoint faalt fail-fast`() {
        val ex = assertThrows<IllegalArgumentException> {
            ProfielServiceEndpointValidator.validate("prod", "http://profiel.intern")
        }
        assertTrue(ex.message!!.contains("BIO 13.2.1"), "moet naar BIO 13.2.1 verwijzen")
        assertTrue(ex.message!!.contains("https://"), "moet https:// noemen")
        assertTrue(
            ex.message!!.contains("http://profiel.intern"),
            "moet de huidige (foutieve) waarde tonen voor diagnose",
        )
    }

    @Test
    fun `prod-profiel met https-endpoint slaagt`() {
        assertDoesNotThrow {
            ProfielServiceEndpointValidator.validate("prod", "https://profiel.intern")
        }
    }

    @Test
    fun `staging-profiel valt onder de TLS-eis`() {
        assertThrows<IllegalArgumentException> {
            ProfielServiceEndpointValidator.validate("staging", "http://profiel.acceptatie")
        }
    }

    @Test
    fun `acceptatie-profiel valt onder de TLS-eis`() {
        assertThrows<IllegalArgumentException> {
            ProfielServiceEndpointValidator.validate("acceptatie", "http://profiel.acceptatie")
        }
    }

    @Test
    fun `onbekend profiel valt onder de TLS-eis (typo-protection)`() {
        // Een typo zoals 'productie' (i.p.v. 'prod') of 'Dev' (i.p.v. 'dev') mag
        // de TLS-eis NIET silent bypassen.
        assertThrows<IllegalArgumentException> {
            ProfielServiceEndpointValidator.validate("productie", "http://profiel.intern")
        }
        assertThrows<IllegalArgumentException> {
            ProfielServiceEndpointValidator.validate("Dev", "http://profiel.intern")
        }
    }
}
