package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.runtime.StartupEvent
import io.smallrye.config.SmallRyeConfigBuilder
import jakarta.ws.rs.GET
import jakarta.ws.rs.HttpMethod
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.Optional

class ManagerverbindingTest {

    private fun verbinding(url: String?, ingesteld: Map<String, String> = CERTIFICAAT) =
        Managerverbinding(Optional.ofNullable(url), SmallRyeConfigBuilder().withDefaultValues(ingesteld).build())

    private fun startlog(verbinding: Managerverbinding): String = Logvanger().use { logvanger ->
        verbinding.controleer(StartupEvent())
        logvanger.tekst()
    }

    private fun startfout(verbinding: Managerverbinding): String =
        assertThrows<IllegalArgumentException> { verbinding.controleer(StartupEvent()) }.message.orEmpty()

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "  "])
    fun `zonder adres is er geen manager, en start het portaal zonder melding`(url: String?) {
        val verbinding = verbinding(url, emptyMap())

        assertFalse(verbinding.ingericht)
        assertEquals("", startlog(verbinding))
    }

    @Test
    fun `met een adres zegt de log dat het certificaat ook kan wijzigen`() {
        val verbinding = verbinding(ADRES)

        assertTrue(verbinding.ingericht)
        assertTrue("FSC_CERTIFICAAT_KAN_WIJZIGEN" in startlog(verbinding))
    }

    @ParameterizedTest
    @ValueSource(strings = ["http://manager:9443", "manager:9443", "manager", "https://", "https:///pad", " https://manager:9443", "https://manager:9443\n"])
    fun `een ander adres dan een volledige https-URL houdt de start tegen`(url: String) {
        assertTrue("MAGAZIJN_FSC_MANAGER_URL is geen volledige https-URL" in startfout(verbinding(url)))
    }

    @Test
    fun `zonder clientcertificaat start het portaal niet`() {
        val alleenCa = mapOf("quarkus.tls.fscmanager.trust-store.pem.certs" to "/certs/ca.pem")

        assertTrue("zonder clientcertificaat" in startfout(verbinding(ADRES, alleenCa)))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "quarkus.tls.trust-all=true",
            "quarkus.tls.fscmanager.trust-all=true",
            "quarkus.tls.fscmanager.hostname-verification-algorithm=NONE",
            "quarkus.rest-client.verify-host=false",
            "quarkus.rest-client.fsc-manager.verify-host=false",
        ],
    )
    fun `zonder controle van het certificaat van de manager start het portaal niet`(instelling: String) {
        val (sleutel, waarde) = instelling.split("=")

        assertTrue(sleutel in startfout(verbinding(ADRES, CERTIFICAAT + (sleutel to waarde))))
    }

    // Het certificaat mag meer dan lezen; dat het portaal niets wijzigt, hangt dus aan deze client.
    @Test
    fun `de client van de manager kan alleen lezen`() {
        val methoden = ContractenClient::class.java.declaredMethods.flatMap { methode ->
            methode.annotations.mapNotNull { it.annotationClass.java.getAnnotation(HttpMethod::class.java)?.value }
        }

        assertEquals(listOf(GET::class.java.getAnnotation(HttpMethod::class.java).value), methoden)
    }

    private companion object {
        const val ADRES = "https://manager.example:9443"

        val CERTIFICAAT = mapOf(
            "quarkus.rest-client.fsc-manager.tls-configuration-name" to "fscmanager",
            "quarkus.tls.fscmanager.key-store.pem.portaal.cert" to "/certs/client.pem",
        )
    }
}
