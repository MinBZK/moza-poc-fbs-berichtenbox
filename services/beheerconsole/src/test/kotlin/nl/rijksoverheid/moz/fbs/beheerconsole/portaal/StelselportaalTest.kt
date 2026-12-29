package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import io.quarkus.runtime.StartupEvent
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import jakarta.enterprise.inject.spi.BeanManager
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.beheerconsole.StelselportaalStart
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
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
@TestSecurity(user = "testgebruiker", roles = [Testrollen.STELSEL_MEEKIJKER], augmentors = [Rolvertaling::class])
class StelselportaalTest {

    @Inject
    lateinit var beans: BeanManager

    @Test
    fun `de start meldt het stelselportaal`() {
        val observers = beans.resolveObserverMethods(StartupEvent()).filter { it.beanClass in PORTAALSTARTS }

        assertEquals(listOf(StelselportaalStart::class.java), observers.map { it.beanClass }, "observeert de start niet, of het andere portaal ook")
        assertEquals(listOf("Beheerportaal: stelsel, rollen stelsel-*"), Startmelding.van { observers.single().notify(it) })
    }

    @Test
    fun `de spec laat geen component van het andere portaal achter`() {
        assertEquals(Specboom.geschreven().onbereikbaar, Specboom.gepubliceerd().onbereikbaar)
    }

    @Test
    fun `de spec beschrijft beide onderdelen`() {
        val spec = Specboom.gepubliceerd()

        assertEquals(setOf("/stelsel", "/ik", "/meldingen", "/openapi.json"), spec.paden)
        assertEquals(setOf("Stelsel", "Ik", "Meldingen", "Specificatie"), spec.tags)
        assertTrue("schemas/Stelseloverzicht" in spec.componenten)
        assertTrue("responses/BadGateway" in spec.componenten)
        assertTrue(spec.componenten.none { "Aanmelding" in it || "Aansluiting" in it || "Afhankelijkhe" in it || "schemas/Wis" in it }, spec.componenten.toString())
    }

    @Test
    fun `de wachtrij van een magazijn ontbreekt`() {
        given().`when`().get("/api/v1/aanmeldingen?status=WACHTEND").then().statusCode(404)
    }

    @Test
    fun `de aansluiting van een magazijn ontbreekt`() {
        given().`when`().get("/api/v1/aansluiting").then().statusCode(404)
        given().`when`().get("/api/v1/afhankelijkheden").then().statusCode(404)
        given().`when`().get("/api/v1/wissen").then().statusCode(404)
        given().`when`().get("/api/v1/certificaten").then().statusCode(404)
        given().`when`().get("/api/v1/contracten").then().statusCode(404)
        given().`when`().get("/api/v1/instellingen").then().statusCode(404)
    }

    @Test
    fun `de spec verwijst alleen naar wat er is`() {
        val spec = Specboom.gepubliceerd()

        assertEquals(emptySet<String>(), spec.ontbrekend)
        spec.valideer()
    }

    @Test
    fun `de schermen zijn die van het stelselportaal`() {
        val bundel = PortaalBundel.lees()
        val app = bundel.tekst

        assertTrue("Beheer berichtenstelsel" in app, "geen stelselportaal in de bundel")
        assertTrue("Beheer van het berichtenstelsel" in app, "geen eigen startscherm in de bundel")
        assertFalse("Beheer van het berichtenmagazijn" in app, "het startscherm van het andere portaal zit in de bundel")
        assertTrue(bundel.scripts.size > 1, "alleen het startscript gelezen: ${bundel.scripts}")
        assertTrue("Deze pagina bestaat niet" in app, "geen melding voor een pad zonder scherm")
        assertFalse("Beheer berichtenmagazijn" in app, "het magazijnportaal zit in de bundel")
        assertFalse("api/v1/aanmeldingen" in app, "de bundel leest de wachtrij van een magazijn")
        assertFalse("api/v1/aansluiting" in app, "de bundel leest de aansluiting van een magazijn")
        assertFalse("api/v1/wissen" in app, "de bundel leest het wissen van een magazijn")
        assertFalse("api/v1/afhankelijkheden" in app, "de bundel leest de afhankelijkheden van een magazijn")
        assertFalse("api/v1/contracten" in app, "de bundel leest de contracten van een magazijn")
        assertFalse("api/v1/certificaten" in app, "de bundel leest de certificaten van een magazijn")
        assertFalse("api/v1/instellingen" in app, "de bundel leest de instellingen van een magazijn")
        assertTrue("api/v1/stelsel" in app, "de bundel roept de API van het stelsel niet aan")
    }

    @Test
    fun `het image houdt zijn naam`() {
        assertEquals("fbs-beheerconsole", ConfigProvider.getConfig().getValue("quarkus.container-image.name", String::class.java))
    }
}
