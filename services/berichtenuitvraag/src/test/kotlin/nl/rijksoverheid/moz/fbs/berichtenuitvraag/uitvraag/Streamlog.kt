package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import com.fasterxml.jackson.core.JsonParseException
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import nl.rijksoverheid.moz.fbs.testhulp.herkenbareDelen
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue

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
