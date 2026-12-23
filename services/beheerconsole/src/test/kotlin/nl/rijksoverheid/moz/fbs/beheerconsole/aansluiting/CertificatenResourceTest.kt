package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import com.atlassian.oai.validator.restassured.OpenApiValidationFilter
import io.quarkus.test.junit.QuarkusMock
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import jakarta.ws.rs.ProcessingException
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Certificaat.StatusEnum
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.StubStelselregister
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.Testketen
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rolvertaling
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Testrollen
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant
import java.util.Optional

@QuarkusTest
@TestProfile(AansluitingProfiel::class)
@TestSecurity(user = "testgebruiker", roles = [Testrollen.MAGAZIJN_A_MEEKIJKER], augmentors = [Rolvertaling::class])
class CertificatenResourceTest {

    private val spec = OpenApiValidationFilter("openapi/beheerconsole-api.yaml")

    private fun registerGeeft(url: String, keten: Testketen = Testketen.geldig, oin: String = Testrollen.MAGAZIJN_A) {
        StubStelselregister.antwoord = { keten.document(Instant.now(), organisaties = listOf(Triple(oin, "Eigen", url))) }
    }

    private fun ingesteld(vararg adressen: Pair<String, Tlsadres>) {
        val instelling = adressen.joinToString(",") { (naam, adres) -> "$naam=$adres" }

        QuarkusMock.installMockForType(Certificaatadressen(Optional.of(instelling)), Certificaatadressen::class.java)
    }

    private fun certificaten(): ValidatableResponse = given().filter(spec).`when`().get("/api/v1/certificaten").then().statusCode(200)

    @AfterEach
    fun herstel() {
        StubStelselregister.antwoord = { error("geen antwoord ingesteld") }
    }

    @Test
    fun `het adres uit het stelseldocument staat vooraan, daarna de ingestelde adressen`() {
        Tlsdienst(Testketen.geldig).use { publiek ->
            Tlsdienst(Testketen.ander, eistClientcertificaat = true).use { inway ->
                registerGeeft("https://${publiek.adres}/pad")
                ingesteld("inway" to inway.adres, "weg" to Tlsadres("bestaat-niet.invalid", 443))

                certificaten()
                    .body("certificaten.naam", equalTo(listOf(CertificatenResource.PUBLIEK, "inway", "weg")))
                    .body("certificaten.adres", equalTo(listOf("${publiek.adres}", "${inway.adres}", "bestaat-niet.invalid:443")))
                    // De testketen is 20 dagen geldig, dus binnen de grens van 28.
                    .body("certificaten.status", equalTo(listOf("VERLOOPT_BINNENKORT", "VERLOOPT_BINNENKORT", "NIET_GELEZEN")))
                    .body("certificaten[0].geldigTot", equalTo(Testketen.geldig.certificaat.notAfter.toInstant().toString()))
                    .body("certificaten[1].geldigVanaf", equalTo(Testketen.ander.certificaat.notBefore.toInstant().toString()))
                    .body("certificaten[1].geldigTot", equalTo(Testketen.ander.certificaat.notAfter.toInstant().toString()))
                    .body("certificaten[2].geldigTot", nullValue())
                    .body("certificaten[2].reden", containsString("niet bereikbaar"))
                    .body("_links.self.href", equalTo("/api/v1/certificaten"))
            }
        }
    }

    @Test
    fun `zonder stelselregister blijven de ingestelde adressen staan`() {
        StubStelselregister.antwoord = { throw ProcessingException("weg") }

        Tlsdienst(Testketen.geldig).use { inway ->
            ingesteld("inway" to inway.adres)

            certificaten()
                .body("certificaten.status", equalTo(listOf("NIET_GELEZEN", "VERLOOPT_BINNENKORT")))
                .body("certificaten[0].reden", containsString("niet opgehaald"))
                .body("certificaten[0].adres", nullValue())
        }
    }

    // Wie het document kan vervalsen, mag het portaal niet naar een adres naar keuze sturen.
    @Test
    fun `een adres uit een ongeldig document wordt niet benaderd`() {
        Tlsdienst(Testketen.geldig).use { dienst ->
            registerGeeft("https://${dienst.adres}/", Testketen.ander)

            certificaten()
                .body("certificaten", hasSize<Any>(1))
                .body("certificaten[0].status", equalTo("NIET_GELEZEN"))
                .body("certificaten[0].reden", containsString("niet te vertrouwen"))

            assertNull(dienst.gevraagd.poll())
        }
    }

    @Test
    fun `het adres van een ander magazijn wordt niet benaderd`() {
        Tlsdienst(Testketen.geldig).use { dienst ->
            registerGeeft("https://${dienst.adres}/", oin = Testrollen.MAGAZIJN_B)

            certificaten().body("certificaten[0].reden", containsString("staat niet in"))

            assertNull(dienst.gevraagd.poll())
        }
    }

    @Test
    fun `een adres zonder https heeft geen certificaat`() {
        registerGeeft("http://magazijn:8090/")

        certificaten()
            .body("certificaten[0].adres", equalTo("http://magazijn:8090/"))
            .body("certificaten[0].reden", containsString("geen https"))
    }

    @Test
    @TestSecurity(user = "ander", roles = [Testrollen.MAGAZIJN_B_MEEKIJKER], augmentors = [Rolvertaling::class])
    fun `een rol bij een ander magazijn geeft geen toegang`() {
        given().filter(spec).`when`().get("/api/v1/certificaten").then().statusCode(403)
    }

    @ParameterizedTest
    @CsvSource(
        "2026-12-31T23:59:59Z,NOG_NIET_GELDIG",
        "2027-01-01T00:00:00Z,GELDIG",
        "2027-05-04T00:00:00Z,GELDIG",
        "2027-05-04T00:00:01Z,VERLOOPT_BINNENKORT",
        "2027-06-01T00:00:00Z,VERLOOPT_BINNENKORT",
        "2027-06-01T00:00:01Z,VERLOPEN",
    )
    fun `de status volgt de geldigheid, met 28 dagen als grens`(nu: Instant, verwacht: StatusEnum) {
        val status = CertificatenResource.status(Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2027-06-01T00:00:00Z"), nu)

        assertEquals(verwacht, status)
    }
}
