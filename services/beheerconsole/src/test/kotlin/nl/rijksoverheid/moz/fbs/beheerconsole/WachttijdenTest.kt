package nl.rijksoverheid.moz.fbs.beheerconsole

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class WachttijdenTest {

    @ParameterizedTest
    @ValueSource(strings = ["stelselregister", "magazijn-beheerpoort", "magazijn-aanlevering", "fsc-manager", "prometheus"])
    fun `een read-timeout van nul wordt bij de start geweigerd, met de naam van de instelling`(client: String) {
        val instelling = "quarkus.rest-client.$client.read-timeout"
        val vorige = System.setProperty(instelling, "0")

        try {
            val fout = assertThrows<IllegalArgumentException> { Wachttijden().toets() }

            assertTrue(instelling in fout.message.orEmpty(), fout.message)
        } finally {
            if (vorige == null) System.clearProperty(instelling) else System.setProperty(instelling, vorige)
        }
    }

    @Test
    fun `de ingestelde waarden zijn bruikbaar`() {
        assertDoesNotThrow { Wachttijden().toets() }
    }
}
