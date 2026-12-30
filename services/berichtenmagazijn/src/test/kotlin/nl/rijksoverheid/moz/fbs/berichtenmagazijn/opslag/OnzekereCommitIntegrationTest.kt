package nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag

import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Logboekafwijkingen
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekafwijkingOpslag
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.Afwijkingstatus
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekMeting
import io.agroal.api.AgroalDataSource
import io.micrometer.core.instrument.MeterRegistry
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.test.junit.QuarkusMock
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import io.restassured.response.Response
import jakarta.inject.Inject
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.retention.HardDeleteKandidaat
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.retention.HardDeleteLdvLogger
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.retention.HardDeleteService
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.UUID

/** De commit duurt langer dan de driver wacht: het magazijn krijgt een fout, de database legt de wijziging toch vast. */
@QuarkusTest
@TestProfile(OnzekereCommitIntegrationTest.KorteTimeout::class)
class OnzekereCommitIntegrationTest {

    @Inject
    lateinit var dataSource: AgroalDataSource

    @Inject
    lateinit var wissen: HardDeleteService

    @Inject
    lateinit var registry: MeterRegistry

    private val berichtId = UUID.randomUUID()

    private val ldv = mockk<HardDeleteLdvLogger>(relaxed = true)

    @Inject
    lateinit var afwijkingen: Logboekafwijkingen

    @Inject
    lateinit var werklijst: LogboekafwijkingOpslag

    @BeforeEach
    fun zetKlaar() {
        QuarkusMock.installMockForType(ldv, HardDeleteLdvLogger::class.java)
        voerUit(
            "CREATE FUNCTION trage_commit() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN PERFORM pg_sleep(6); " +
                "IF TG_ARGV[0] = ''weiger'' THEN RAISE EXCEPTION ''commit geweigerd''; END IF; RETURN NULL; END'",
        )
    }

    @AfterEach
    fun ruimOp() {
        // Wacht tegelijk op een commit die nog loopt.
        voerUit(
            "DROP FUNCTION IF EXISTS trage_commit() CASCADE",
            "DELETE FROM bericht_status WHERE bericht_db_id IN (SELECT id FROM berichten WHERE bericht_id = '$berichtId')",
            "DELETE FROM berichten WHERE bericht_id = '$berichtId'",
        )
    }

    @Test
    fun `een bericht dat toch gewist blijkt, krijgt zijn logregel`() {
        bewaar(verwijderdOp = "now() - interval '3000 days'")
        vertraagCommitNa("DELETE ON berichten")

        val resultaat = wissen.run()

        assertEquals(1, resultaat.totaalVerwijderd)
        assertEquals(0, resultaat.fouten)
        assertEquals(0, tel("bericht_id = '$berichtId'"))
        verify(exactly = 1) { ldv.logHardDelete(match<HardDeleteKandidaat> { it.berichtId == berichtId }) }
    }

    @Test
    fun `een bericht dat na een onzekere commit teruggedraaid blijkt, krijgt geen logregel`() {
        bewaar(verwijderdOp = "now() - interval '3000 days'")
        vertraagCommitNa("DELETE ON berichten", uitkomst = "weiger")

        val resultaat = wissen.run()

        assertEquals(0, resultaat.totaalVerwijderd)
        assertEquals(1, resultaat.fouten)
        assertEquals(1, tel("bericht_id = '$berichtId'"))
        verify(exactly = 0) { ldv.logHardDelete(any()) }
    }

    @Test
    fun `een verwijdering met onzekere uitkomst geeft een waarschuwing over het logboek`() {
        bewaar(verwijderdOp = "NULL")
        vertraagCommitNa("UPDATE ON berichten")
        val voor = waarschuwingen()

        verwijder(berichtId, EIGENAAR).then().statusCode(500)

        assertEquals(1.0, waarschuwingen() - voor)
        // Wacht op de commit die nog loopt; pas een volgende query ziet haar resultaat.
        voerUit("SELECT id FROM berichten WHERE bericht_id = '$berichtId' FOR SHARE")
        assertEquals(1, tel("bericht_id = '$berichtId' AND verwijderd_op IS NOT NULL"))

        afwijkingen.bewaar()

        val geval = werklijst.lees(Afwijkingstatus.OPEN, 0, 100).afwijkingen.map { it.afwijking }.single { "$berichtId" in it.betreft }

        assertEquals(LogboekMeting.Waarschuwing.OPSLAG_ONZEKER to "verwijderen berichtId=$berichtId", geval.soort to geval.betreft)
    }

    @Test
    fun `een statuswijziging met onzekere uitkomst geeft een waarschuwing over het logboek`() {
        bewaar(verwijderdOp = "NULL")
        vertraagCommitNa("INSERT OR UPDATE ON bericht_status")
        val voor = waarschuwingen()

        markeerGelezen().then().statusCode(500)

        assertEquals(1.0, waarschuwingen() - voor)
    }

    @Test
    fun `een geweigerd verzoek geeft geen waarschuwing`() {
        bewaar(verwijderdOp = "NULL")
        val voor = waarschuwingen()

        verwijder(UUID.randomUUID(), EIGENAAR).then().statusCode(404)
        verwijder(berichtId, ANDER).then().statusCode(403)
        verwijder(berichtId, EIGENAAR).then().statusCode(204)
        markeerGelezen().then().statusCode(410)

        assertEquals(0.0, waarschuwingen() - voor)
    }

    private fun verwijder(id: UUID, ontvanger: String): Response =
        given().header("X-Ontvanger", "BSN:$ontvanger").delete("/api/v1/berichten/$id")

    private fun markeerGelezen(): Response =
        given().header("X-Ontvanger", "BSN:$EIGENAAR")
            .contentType("application/merge-patch+json")
            .body("""{"gelezen": true}""")
            .patch("/api/v1/berichten/$berichtId")

    private fun waarschuwingen(): Double =
        registry.get("fbs.logboek.waarschuwing").tag("code", "LDV_OPSLAG_ONZEKER").counter().count()

    private fun bewaar(verwijderdOp: String) = voerUit(
        "INSERT INTO berichten (bericht_id, afzender, ontvanger_type, ontvanger_waarde, onderwerp, inhoud, " +
            "tijdstip_ontvangst, publicatietijdstip, verwijderd_op) VALUES ('$berichtId', '00000001003214345000', 'BSN', " +
            "'$EIGENAAR', 'test', 'test', now() - interval '3000 days', now(), $verwijderdOp)",
    )

    /** Een uitgestelde trigger loopt pas tijdens de COMMIT. */
    private fun vertraagCommitNa(bewerking: String, uitkomst: String = "slaag") = voerUit(
        "CREATE CONSTRAINT TRIGGER trage_commit AFTER $bewerking DEFERRABLE INITIALLY DEFERRED " +
            "FOR EACH ROW EXECUTE FUNCTION trage_commit('$uitkomst')",
    )

    private fun voerUit(vararg sql: String) = dataSource.connection.use { connection ->
        // De korte timeout is voor de code onder test, niet voor het klaarzetten en opruimen.
        connection.setNetworkTimeout(Runnable::run, RUIM_MS)
        connection.createStatement().use { statement -> sql.forEach(statement::execute) }
    }

    private fun tel(voorwaarde: String): Int = dataSource.connection.use { connection ->
        connection.setNetworkTimeout(Runnable::run, RUIM_MS)

        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT count(*) FROM berichten WHERE $voorwaarde").use { rij ->
                rij.next()
                rij.getInt(1)
            }
        }
    }

    class KorteTimeout : QuarkusTestProfile {
        override fun getConfigOverrides(): Map<String, String> = mapOf(
            "quarkus.datasource.jdbc.network-timeout" to "4s",
            // Merkt de server het vertrek van de client tijdens de commit, dan draait hij die terug.
            "quarkus.datasource.jdbc.additional-jdbc-properties.options" to "-c client_connection_check_interval=0",
        )
    }

    private companion object {
        const val EIGENAAR = "999993653"
        const val ANDER = "123456782"
        const val RUIM_MS = 15_000
    }
}
