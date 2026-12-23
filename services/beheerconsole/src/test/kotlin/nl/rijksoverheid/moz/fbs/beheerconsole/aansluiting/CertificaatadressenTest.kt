package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import io.quarkus.runtime.StartupEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.Optional

class CertificaatadressenTest {

    private fun adressen(instelling: String?) = Certificaatadressen(Optional.ofNullable(instelling))

    @ParameterizedTest
    @ValueSource(strings = ["", " ", ",", " , "])
    fun `zonder adressen is de lijst leeg`(instelling: String) {
        assertEquals(emptyMap<String, Tlsadres>(), adressen(instelling).adressen)
        assertEquals(emptyMap<String, Tlsadres>(), adressen(null).adressen)
    }

    @Test
    fun `een of meer adressen, in volgorde en met ruimte eromheen`() {
        assertEquals(mapOf("inway" to Tlsadres("inway.example", 443)), adressen("inway=inway.example:443").adressen)
        assertEquals(
            listOf("de manager" to Tlsadres("manager", 8443), "inway" to Tlsadres("10.0.0.1", 65535)),
            adressen(" de manager = manager:8443 ,\n inway=10.0.0.1:65535,").adressen.toList(),
        )
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "inway", "inway=", "=host:443", " =host:443", "inway=host", "inway=host:", "inway=:443", "inway=host:0",
            "inway=host:65536", "inway=host:99999", "inway=host:44a", "inway=https://host:443", "inway=ho st:443", "a=b=host:443",
        ],
    )
    fun `een regel die niet klopt, houdt de start tegen en staat in de melding`(regel: String) {
        val fout = assertThrows<IllegalArgumentException> { adressen("goed=host:443,$regel").controleer(StartupEvent()) }

        assertTrue("'${regel.trim()}'" in fout.message.orEmpty(), fout.message)
    }

    @Test
    fun `twee keer dezelfde naam houdt de start tegen`() {
        val fout = assertThrows<IllegalArgumentException> { adressen("a=x:1,b=y:2,a=z:3").controleer(StartupEvent()) }

        assertTrue(fout.message.orEmpty().endsWith(": a"), fout.message)
    }
}
