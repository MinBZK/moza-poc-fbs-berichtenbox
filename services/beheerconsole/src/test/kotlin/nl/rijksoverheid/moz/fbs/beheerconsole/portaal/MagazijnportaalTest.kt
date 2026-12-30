package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import io.quarkus.runtime.StartupEvent
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.enterprise.inject.spi.BeanManager
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.beheerconsole.MagazijnportaalStart
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Magazijnantwoorden
import org.eclipse.microprofile.config.ConfigProvider
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Het magazijnportaal: gebouwd met `beheerconsole.portaal=magazijn`. De instellingen van het
 * stelseldocument zijn leeg, zodat de start zelf bewijst dat dit portaal ze niet vraagt.
 */
class MagazijnportaalProfiel : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> = mapOf(
        Portaal.SLEUTEL to Portaal.MAGAZIJN,
        "beheerconsole.stelseldocument.root" to "",
        "beheerconsole.stelseldocument.uitgever" to "",
        "beheerconsole.stelseldocument.omgeving" to "",
        "quarkus.rest-client.stelselregister.url" to "",
        "quarkus.rest-client.magazijn-beheerpoort.url" to "",
    )
}

@QuarkusTest
@TestProfile(MagazijnportaalProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class MagazijnportaalTest {

    @Inject
    lateinit var beans: BeanManager

    @Test
    fun `de start meldt het magazijnportaal`() {
        val observers = beans.resolveObserverMethods(StartupEvent()).filter { it.beanClass in PORTAALSTARTS }

        assertEquals(listOf(MagazijnportaalStart::class.java), observers.map { it.beanClass }, "observeert de start niet, of het andere portaal ook")
        assertEquals(listOf("Beheerportaal: magazijn, rollen magazijn-${Testrollen.MAGAZIJN_A}-*"), Startmelding.van { observers.single().notify(it) })
    }

    @Test
    fun `een link naar een scherm van het stelselportaal krijgt de app`() {
        given().accept("text/html").`when`().get("/stelsel").then().statusCode(200).body(containsString("<div id=\"root\">"))
    }

    // Ook zonder rol: juist wie bij de verkeerde organisatie zit, moet zien welke het is.
    @Test
    @TestSecurity(user = "zonder-rol", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `ik noemt de OIN van het magazijn, ook zonder rol`() {
        given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml"))
            .`when`().get("/api/v1/ik").then()
            .statusCode(200)
            .body("rollen", empty<Any>())
            .body("oin", equalTo(Testrollen.MAGAZIJN_A))
    }

    @Test
    fun `de API van het stelsel ontbreekt`() {
        given().`when`().get("/api/v1/stelsel").then().statusCode(404)
    }

    @Test
    fun `de meldingen zijn er wel`() {
        given().`when`().get("/api/v1/meldingen").then().statusCode(200)
    }

    @Test
    fun `zonder adres van het magazijn zegt de wachtrij dat het portaal niet is ingericht`() {
        given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml"))
            .`when`().get("/api/v1/aanmeldingen?status=WACHTEND").then()
            .statusCode(502)
            .contentType("application/problem+json")
            .body("type", equalTo("urn:fbs:fout:configuratie-mismatch"))
    }

    @Test
    @TestSecurity(user = "alice", roles = [Testrollen.MAGAZIJN_A_BEHEERDER], augmentors = [Rolvertaling::class])
    fun `zonder adres van het magazijn zegt aanleveren dat het portaal niet is ingericht`() {
        given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml"))
            .header("Origin", RestAssured.baseURI + ":" + RestAssured.port).header("X-Beheerportaal", "scherm").contentType(ContentType.JSON)
            .body(Magazijnantwoorden.AANLEVERING_KAAL)
            .`when`().post("/api/v1/aanleveringen").then()
            .statusCode(502)
            .body("type", equalTo("urn:fbs:fout:configuratie-mismatch"))
    }

    @Test
    @TestSecurity(user = "meekijker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `zonder FSC-manager zijn de contracten niet ingericht, en dat is geen fout`() {
        given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml"))
            .`when`().get("/api/v1/contracten").then()
            .statusCode(200)
            .body("ingericht", equalTo(false))
            .body("contracten.size()", equalTo(0))
    }

    @Test
    fun `zonder Prometheus zijn de afhankelijkheden niet ingericht, en dat is geen fout`() {
        given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml"))
            .`when`().get("/api/v1/afhankelijkheden").then()
            .statusCode(200)
            .body("ingericht", equalTo(false))
            .body("afhankelijkheden", empty<Any>())
            .body("containsKey('dashboardUrl')", equalTo(false))
    }

    @Test
    fun `zonder Prometheus is het wissen niet ingericht, en dat is geen fout`() {
        given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml"))
            .`when`().get("/api/v1/wissen").then()
            .statusCode(200)
            .body("ingericht", equalTo(false))
            .body("containsKey('stand')", equalTo(false))
            .body("containsKey('fouten')", equalTo(false))
    }

    @Test
    fun `zonder stelselregister zegt de aansluiting dat het portaal niet is ingericht`() {
        given().filter(OpenApiValidationFilter("openapi/beheerconsole-api.yaml"))
            .`when`().get("/api/v1/aansluiting").then()
            .statusCode(502)
            .contentType("application/problem+json")
            .body("type", equalTo("urn:fbs:fout:configuratie-mismatch"))
    }

    @Test
    fun `de spec beschrijft alleen dit portaal`() {
        val spec = Specboom.gepubliceerd()

        assertEquals(setOf("/aanleveringen", "/aanmeldingen", "/aanmeldingen/_heraanbieden", "/aansluiting", "/afhankelijkheden", "/certificaten", "/contracten", "/handelingen", "/ik", "/instellingen", "/logboekafwijkingen", "/logboekafwijkingen/_afhandelen", "/meldingen", "/openapi.json", "/wissen"), spec.paden)
        assertEquals(setOf("Aanleveringen", "Aanmeldingen", "Aansluiting", "Afhankelijkheden", "Certificaten", "Contracten", "Handelingen", "Ik", "Instellingen", "Logboek", "Meldingen", "Specificatie", "Wissen"), spec.tags)
        assertTrue(spec.componenten.none { "Stelsel" in it }, spec.componenten.toString())
        assertTrue("schemas/Aanmeldingenlijst" in spec.componenten)
    }

    @Test
    fun `het gepubliceerde document is de geschreven spec van dit portaal`() {
        assertEquals(Specboom.geschreven().voor(Portaal.MAGAZIJN), Specboom.gepubliceerd())
    }

    @Test
    fun `de spec laat geen component van het stelsel achter`() {
        assertEquals(Specboom.geschreven().onbereikbaar, Specboom.gepubliceerd().onbereikbaar)
    }

    @Test
    fun `de spec haalt niets weg waar nog naar verwezen wordt`() {
        val spec = Specboom.gepubliceerd()

        assertEquals(emptySet<String>(), spec.ontbrekend)
        spec.valideer()
    }

    @Test
    fun `de spec noemt het stelselonderdeel niet`() {
        given().`when`().get("/openapi.json").then()
            .body(not(containsString("/stelsel")))
            .body(not(containsString("deelnemende organisaties")))
    }

    @Test
    fun `de schermen zijn die van het magazijnportaal`() {
        val bundel = PortaalBundel.lees()
        val app = bundel.tekst

        assertTrue("Beheer berichtenmagazijn" in app, "geen magazijnportaal in de bundel")
        assertTrue("Beheer van het berichtenmagazijn" in app, "geen eigen startscherm in de bundel")
        assertFalse("Beheer van het berichtenstelsel" in app, "het startscherm van het andere portaal zit in de bundel")
        assertTrue(bundel.scripts.size > 1, "alleen het startscript gelezen: ${bundel.scripts}")
        assertTrue("Deze pagina bestaat niet" in app, "geen melding voor een pad zonder scherm")
        assertFalse("Beheer berichtenstelsel" in app, "het stelselportaal zit in de bundel")
        assertFalse("api/v1/stelsel" in app, "de bundel roept de API van het stelsel aan")
        assertTrue("api/v1/aanmeldingen" in app, "de bundel leest de wachtrij van het magazijn niet")
        assertTrue("api/v1/aansluiting" in app, "de bundel leest de aansluiting van het magazijn niet")
        assertTrue("api/v1/wissen" in app, "de bundel leest de gegevens over het wissen niet")
        assertTrue("api/v1/afhankelijkheden" in app, "de bundel leest de afhankelijkheden van het magazijn niet")
        assertTrue("api/v1/contracten" in app, "de bundel leest de contracten van het magazijn niet")
        assertTrue("api/v1/certificaten" in app, "de bundel leest de certificaten van het magazijn niet")
        assertTrue("api/v1/handelingen" in app, "de bundel leest de handelingen bij het magazijn niet")
        assertTrue("api/v1/logboekafwijkingen" in app, "de bundel leest de werklijst van het logboek niet")
        assertTrue("api/v1/aanleveringen" in app, "de bundel levert niet aan bij het magazijn")
        assertTrue("api/v1/instellingen" in app, "de bundel leest de instellingen van het magazijn niet")
    }

    @Test
    fun `het image heeft een eigen naam`() {
        assertEquals("fbs-magazijnportaal", ConfigProvider.getConfig().getValue("quarkus.container-image.name", String::class.java))
    }

    @Test
    @TestSecurity(user = "ander-magazijn", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een rol van een ander magazijn geeft hier niets`() {
        given().`when`().get("/api/v1/meldingen").then().statusCode(403).body("type", equalTo("urn:fbs:fout:geen-toegang"))
        given().`when`().get("/api/v1/ik").then().statusCode(200).body("rollen", empty<Any>())
    }

    @Test
    @TestSecurity(user = "stelselbeheer", roles = [Testrollen.STELSEL_BEHEERDER], augmentors = [Rolvertaling::class])
    fun `een rol van het stelselportaal geeft hier niets`() {
        given().`when`().get("/api/v1/meldingen").then().statusCode(403)
    }

    @Test
    @TestSecurity(
        user = "beide-magazijnen",
        roles = [Testrollen.MAGAZIJN_A_MEEKIJKER, "magazijn-${Testrollen.MAGAZIJN_B}-beheerder"],
        augmentors = [Rolvertaling::class],
    )
    fun `met rollen voor twee magazijnen gelden hier alleen die van dit magazijn`() {
        given().`when`().get("/api/v1/ik").then().statusCode(200).body("rollen", contains("meekijker"))
    }
}
