package nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag

import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import jakarta.transaction.UserTransaction
import nl.rijksoverheid.moz.fbs.testhulp.ALLES
import nl.rijksoverheid.moz.fbs.testhulp.DATABASE_MET_RIJEN
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Hibernate en de driver kunnen elke rij die ze schrijven of lezen in de log zetten, met ontvanger en berichttekst. */
@QuarkusTest
class DatabaserijenUitDeLogTest {

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    lateinit var transactie: UserTransaction

    @Test
    fun `de categorieën die rijen loggen, staan vast op INFO, ook voor een DEBUG op de categorie zelf`() {
        val config = ConfigProvider.getConfig()

        DATABASE_MET_RIJEN.forEach { categorie ->
            listOf("level", "min-level").forEach { sleutel ->
                assertEquals("INFO", config.getValue("quarkus.log.category.\"$categorie\".$sleutel", String::class.java), "$categorie $sleutel")
            }
        }
    }

    /**
     * De test-JVM past de klem niet toe, dus met de root open is te zien wie er rijen logt. Dat moeten
     * precies de geklemde categorieën zijn: een erbij is een lek, een eraf bewaakt niets meer.
     */
    @Test
    fun `alleen geklemde categorieën loggen de inhoud van een rij`() {
        val bronnen = Logvanger(open = ALLES).use { logvanger ->
            doorloopLevensloop()

            // Per waarde, zodat een categorie die er maar één citeert ook opvalt.
            WAARDEN.associateWith { logvanger.bronnenVan(listOf(it)) }
        }

        WAARDEN.forEach { assertEquals(DATABASE_MET_RIJEN.toSet(), bronnen[it], "wie logt '$it'") }
    }

    /** Aanleveren, lezen, in een map zetten, een mislukte aanmelding met fouttekst, en verwijderen. */
    private fun doorloopLevensloop() {
        val berichtId = given().contentType(ContentType.JSON)
            .body(
                """
                {
                  "afzender": "00000001003214345000",
                  "ontvanger": {"type": "BSN", "waarde": "$BSN"},
                  "onderwerp": "$ONDERWERP",
                  "inhoud": "$INHOUD",
                  "bijlagen": [{"naam": "$BIJLAGE", "mimeType": "application/pdf", "inhoud": "JVBERi0xLjQK"}]
                }
                """.trimIndent(),
            )
            .`when`().post("/api/v1/aanleveringen")
            .then().statusCode(201)
            .extract().path<String>("berichtId")
        val pad = "/api/v1/berichten/$berichtId"

        namensOntvanger().`when`().get(pad).then().statusCode(200)
        namensOntvanger().contentType("application/merge-patch+json").body("""{"map": "$MAP"}""")
            .`when`().patch(pad).then().statusCode(200)

        transactie.begin()

        try {
            entityManager.createNativeQuery(
                """
                UPDATE publicatie_deliveries SET laatste_fout = :fout
                WHERE bericht_db_id = (SELECT id FROM berichten WHERE bericht_id = CAST(:berichtId AS uuid))
                """.trimIndent(),
            ).setParameter("fout", FOUTTEKST).setParameter("berichtId", berichtId).executeUpdate()
            entityManager.createQuery("SELECT d FROM PublicatieDeliveryEntity d WHERE d.laatsteFout = :fout")
                .setParameter("fout", FOUTTEKST).resultList
            entityManager.flush()
        } finally {
            transactie.rollback()
        }

        namensOntvanger().`when`().delete(pad).then().statusCode(204)
    }

    private fun namensOntvanger() = given().header("X-Ontvanger", "BSN:$BSN")

    private companion object {
        const val BSN = "999993653"
        const val ONDERWERP = "Onderwerpkanarie"
        const val INHOUD = "Inhoudkanarie"
        const val BIJLAGE = "Bijlagekanarie.pdf"
        const val MAP = "Mapkanarie"
        const val FOUTTEKST = "Foutkanarie"

        val WAARDEN = listOf(BSN, ONDERWERP, INHOUD, BIJLAGE, MAP, FOUTTEKST)
    }
}
