package nl.rijksoverheid.moz.fbs.beheerconsole

import io.quarkus.test.junit.QuarkusTest
import nl.rijksoverheid.moz.fbs.beheerconsole.portaal.Specboom
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Wat de dienst publiceert, is de geschreven spec, zonder wat alleen bij het magazijnportaal hoort:
 * niet het skelet dat SmallRye uit de code afleidt, want dat mist servers, contact, headers en
 * foutresponses. Gelijk als boom, dus volgorde telt niet. `MagazijnportaalTest` toetst hetzelfde voor
 * het andere portaal.
 */
@QuarkusTest
class GepubliceerdeSpecTest {

    @Test
    fun `het gepubliceerde document is de geschreven spec van dit portaal`() {
        assertEquals(Specboom.geschreven().voor(Portaal.STELSEL), Specboom.gepubliceerd())
    }
}
