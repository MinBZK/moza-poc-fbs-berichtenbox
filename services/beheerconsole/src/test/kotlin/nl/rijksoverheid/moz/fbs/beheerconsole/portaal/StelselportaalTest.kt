package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import io.quarkus.test.junit.QuarkusTest
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Het stelselportaal, de standaardbuild: de tegenhanger van [MagazijnportaalTest]. Zonder deze kant
 * zou een bundel of spec die nooit iets van het stelsel bevat, die tests ook laten slagen.
 */
@QuarkusTest
class StelselportaalTest {

    @Test
    fun `de spec beschrijft beide onderdelen`() {
        val spec = Specboom.gepubliceerd()

        assertEquals(setOf("/stelsel", "/meldingen", "/openapi.json"), spec.paden)
        assertEquals(setOf("Stelsel", "Meldingen", "Specificatie"), spec.tags)
        assertTrue("schemas/Stelseloverzicht" in spec.componenten)
        assertTrue("responses/BadGateway" in spec.componenten)
    }

    @Test
    fun `de schermen zijn die van het stelselportaal`() {
        val app = PortaalBundel.lees()

        assertTrue("Beheer berichtenstelsel" in app, "geen stelselportaal in de bundel")
        assertFalse("Beheer berichtenmagazijn" in app, "het magazijnportaal zit in de bundel")
        assertTrue("api/v1/stelsel" in app, "de bundel roept de API van het stelsel niet aan")
    }

    @Test
    fun `het image houdt zijn naam`() {
        assertEquals("fbs-beheerconsole", ConfigProvider.getConfig().getValue("quarkus.container-image.name", String::class.java))
    }
}
