package nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag

import io.agroal.api.AgroalDataSource
import io.micrometer.core.instrument.MeterRegistry
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.test.junit.QuarkusMock
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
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

    @BeforeEach
    fun zetKlaar() {
        QuarkusMock.installMockForType(ldv, HardDeleteLdvLogger::class.java)
        voerUit(
            "CREATE FUNCTION trage_commit() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN PERFORM pg_sleep(3); RETURN NULL; END'",
        )
    }

    @AfterEach
    fun ruimOp() {
        // Wacht tegelijk op een commit die nog loopt.
        voerUit("DROP FUNCTION IF EXISTS trage_commit() CASCADE", "DELETE FROM berichten WHERE bericht_id = '$berichtId'")
    }

    @Test
    fun `een bericht dat toch gewist blijkt, krijgt zijn logregel`() {
        bewaar(verwijderdOp = "now() - interval '3000 days'")
        vertraagCommitNa("DELETE")

        val resultaat = wissen.run()

        assertEquals(1, resultaat.totaalVerwijderd)
        assertEquals(0, resultaat.fouten)
        assertEquals(0, tel("bericht_id = '$berichtId'"))
        verify(exactly = 1) { ldv.logHardDelete(match<HardDeleteKandidaat> { it.berichtId == berichtId }) }
    }

    @Test
    fun `een verwijdering met onzekere uitkomst geeft een waarschuwing over het logboek`() {
        bewaar(verwijderdOp = "NULL")
        vertraagCommitNa("UPDATE")
        val voor = waarschuwingen()

        given().header("X-Ontvanger", "BSN:$BSN").delete("/api/v1/berichten/$berichtId").then().statusCode(500)

        assertEquals(1.0, waarschuwingen() - voor)
        // Wacht op de commit die nog loopt; pas een volgende query ziet haar resultaat.
        voerUit("SELECT id FROM berichten WHERE bericht_id = '$berichtId' FOR SHARE")
        assertEquals(1, tel("bericht_id = '$berichtId' AND verwijderd_op IS NOT NULL"))
    }

    private fun waarschuwingen(): Double =
        registry.get("fbs.logboek.waarschuwing").tag("code", "LDV_OPSLAG_ONZEKER").counter().count()

    private fun bewaar(verwijderdOp: String) = voerUit(
        "INSERT INTO berichten (bericht_id, afzender, ontvanger_type, ontvanger_waarde, onderwerp, inhoud, " +
            "tijdstip_ontvangst, publicatietijdstip, verwijderd_op) VALUES ('$berichtId', '00000001003214345000', 'BSN', " +
            "'$BSN', 'test', 'test', now() - interval '3000 days', now(), $verwijderdOp)",
    )

    /** Een uitgestelde trigger loopt pas tijdens de COMMIT. */
    private fun vertraagCommitNa(bewerking: String) = voerUit(
        "CREATE CONSTRAINT TRIGGER trage_commit AFTER $bewerking ON berichten DEFERRABLE INITIALLY DEFERRED " +
            "FOR EACH ROW EXECUTE FUNCTION trage_commit()",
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
            "quarkus.datasource.jdbc.network-timeout" to "2s",
            // Merkt de server het vertrek van de client tijdens de commit, dan draait hij die terug.
            "quarkus.datasource.jdbc.new-connection-sql" to "SET client_connection_check_interval = 0",
        )
    }

    private companion object {
        const val BSN = "999993653"
        const val RUIM_MS = 15_000
    }
}
