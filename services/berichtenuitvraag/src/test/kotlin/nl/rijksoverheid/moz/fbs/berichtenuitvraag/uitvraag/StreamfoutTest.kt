package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import com.fasterxml.jackson.core.JsonParseException
import jakarta.ws.rs.WebApplicationException
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StreamfoutTest {

    @Test
    fun `een WebApplicationException houdt zijn status`() {
        val fout = WebApplicationException("Er loopt al een ophaalronde", 409)

        assertSame(fout, streamfout(fout))
    }

    @Test
    fun `een andere fout verliest de meldingen van de hele keten`() {
        val spoor = streamfout(IllegalStateException("bericht voor 999990019", JsonParseException(null, "999990019")))

        assertFalse("999990019" in spoor.stackTraceToString(), spoor.stackTraceToString())
        assertTrue(JsonParseException::class.java.name in spoor.stackTraceToString())
    }
}

/**
 * Quarkus REST logt een stream die na het openen afbreekt zelf. Die regel wordt hier eerst geëist: zonder
 * hem zou de toets op de inhoud niets zeggen.
 */
internal fun assertAfgebrokenZonderMelding(vanger: Logvanger) {
    val log = vanger.tekst()

    assertTrue("Exception in SSE server handling" in log, log)
    assertTrue(JsonParseException::class.java.name in log, log)
    herkenbareDelen("999990019").forEach { deel -> assertFalse(deel in log, "'$deel' in: $log") }
}
