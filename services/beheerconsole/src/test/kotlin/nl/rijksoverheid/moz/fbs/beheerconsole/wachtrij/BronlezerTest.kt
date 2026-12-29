package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.netty.handler.codec.PrematureChannelClosureException
import io.vertx.core.http.HttpClosedException
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.ongeldigeHttp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BronlezerTest {

    private val lezer = Bronlezer("Het magazijn", "Wachtrij", "het token")

    @Test
    fun `een afgebroken of ongeldig antwoord is een ketenfout, met de oorzaak in de log`() {
        mapOf(
            HttpClosedException("weg") to "verbrak de verbinding vóór het einde van zijn antwoord",
            PrematureChannelClosureException("weg") to "verbrak de verbinding vóór het einde van zijn antwoord",
            ongeldigeHttp() to "stuurde geen geldige HTTP",
        ).forEach { (oorzaak, reden) ->
            val (fout, log) = Logvanger().use { vanger ->
                assertThrows<FbsFoutException> { lezer.lees<String> { throw oorzaak } } to vanger.tekst()
            }

            assertEquals(Foutcode.KETEN_FOUT, fout.foutcode)
            assertTrue("het magazijn $reden" in log, log)
        }
    }

    @Test
    fun `een eigen fout blijft een eigen fout`() {
        val eigen = IllegalStateException("bug")

        assertSame(eigen, assertThrows<IllegalStateException> { lezer.lees<String> { throw eigen } })
    }
}
