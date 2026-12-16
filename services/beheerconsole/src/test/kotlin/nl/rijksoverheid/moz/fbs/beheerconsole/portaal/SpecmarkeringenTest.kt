package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Het filter kijkt alleen op de plekken in [PLEK]. Een markering daarbuiten zou stil in beide
 * portalen blijven staan, ook met een tikfout; deze test leest daarom de geschreven spec zelf.
 */
class SpecmarkeringenTest {

    private companion object {
        val PLEK = Regex("""^/tags/\d+$|^/paths/[^/]+(/(get|put|post|delete|options|head|patch|trace))?$|^/components/(schemas|responses)/[^/]+$""")
    }

    @Test
    fun `de spec heeft markeringen`() {
        assertTrue(Specboom.geschreven().markeringen.isNotEmpty())
    }

    @Test
    fun `elke markering staat op een plek die het filter kent en noemt een bekend portaal`() {
        Specboom.geschreven().markeringen.forEach { (plek, waarde) ->
            assertTrue(PLEK.matches(plek), "markering op $plek wordt door het filter genegeerd")
            assertTrue(waarde.isTextual && waarde.asText() in Portaal.ALLE, "markering op $plek is $waarde")
        }
    }
}
