package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import com.fasterxml.jackson.databind.ObjectMapper
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.opentelemetry.api.OpenTelemetry
import io.micrometer.core.instrument.Metrics
import io.quarkus.arc.Arc
import io.quarkus.test.junit.QuarkusMock
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.enterprise.inject.Instance
import jakarta.inject.Inject
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekWriteException
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.ProcessingHandler
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.BerichtOpslagService
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.Berichtaanlevering
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.aanlever.BijlageInvoer
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal.MetDeHandAanleveren
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerder
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerhandelingen
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen.Beheerrol
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.opslag.Bericht
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.CloudEvent
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.CloudEventBuilder
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.DownstreamClient
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.DownstreamHttpServer
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.LeveringMislukt
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieClaimVerwerker
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieConfig
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.PublicatieStream
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.Publicatiedoel
import nl.rijksoverheid.moz.fbs.common.LdvFoutSamenvatting
import nl.rijksoverheid.moz.fbs.kern.exception.DomainValidationException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.time.Instant
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import javax.sql.DataSource

/**
 * Borgt tegen een echte PostgreSQL hoe de uitkomst van een verwerking in het logboek landt.
 * Een verwerking die zeker mislukt ná haar bevestigde logregel krijgt een ERROR-child onder
 * die logregel, met dezelfde betrokkene en verwerkingsactiviteit. Leesregel: een logregel op
 * `UNSET` zonder ERROR-child is geslaagd.
 *
 * De mock-tests borgen de volgorde van aanroepen; deze test borgt wat er daadwerkelijk in de
 * tabel komt, en wat er gebeurt als het logboek een schrijfactie weigert.
 *
 * De test-downstream wijst naar een gesloten poort: elke leverpoging is een geweigerde
 * verbinding, dus zeker niet verzonden. Tests die een antwoordende afnemer nodig hebben
 * zetten er met [leverAanStub] een eigen server voor. De scheduler staat in tests uit; de tests verwerken
 * hun eigen claim stap voor stap, na de openstaande claims van andere tests te hebben
 * afgesloten — anders bepaalt de backoff-timing welke claim een stap oppakt.
 * Elke test gebruikt een eigen ontvanger en ruimt zijn logboek-rijen na afloop op. Berichten
 * en claims blijven staan; daarom sluit een test die claims verwerkt de andere eerst af.
 */
@QuarkusTest
@TestProfile(LdvPostgresIntegrationTest.LdvAanProfile::class)
class LdvUitkomstIntegrationTest {

    @Inject
    lateinit var dataSource: DataSource

    @Inject
    lateinit var verwerker: PublicatieClaimVerwerker

    @Inject
    lateinit var stream: PublicatieStream

    @Inject
    lateinit var objectMapper: ObjectMapper

    @Inject
    lateinit var metDeHand: MetDeHandAanleveren

    @Inject
    lateinit var afwijkingen: Logboekafwijkingen

    @Inject
    lateinit var werklijst: LogboekafwijkingOpslag

    private var ontvanger: String? = null
    private var afnemer: DownstreamHttpServer? = null
    private var stubClient: DownstreamClient? = null

    @AfterEach
    fun ruimOp() {
        // Een test die halverwege faalt mag geen interrupt-vlag achterlaten voor de opruiming.
        Thread.interrupted()

        // De triggers eerst: blijft er een staan, dan faalt elke latere aanlevering in deze
        // database zonder herkenbare oorzaak.
        try {
            voerUit("DROP TRIGGER IF EXISTS $WEIGER_TRIGGER ON logboek_dataverwerkingen")
            voerUit("DROP TRIGGER IF EXISTS $WEIGER_TRIGGER ON publicatie_deliveries")
            voerUit("DROP TRIGGER IF EXISTS $WEIGER_TRIGGER ON beheerhandelingen")
            voerUit("DROP FUNCTION IF EXISTS $WEIGER_TRIGGER()")
            ontvanger?.let { bsn ->
                voerUit("DELETE FROM logboek_dataverwerkingen WHERE attributes->>'dpl.core.data_subject_id' = '$bsn'")
            }
        } finally {
            // De vervangende client is geen bean; zonder dit blijft zijn HttpClient open.
            stubClient?.stop()
            stubClient = null
            afnemer?.close()
            afnemer = null
        }
    }

    @Test
    fun `een opslagfout na de bevestigde logregel staat als ERROR-child in het logboek`() {
        val bsn = gebruik(ONTVANGER_AANLEVEREN)
        installeerFalendeOpslag("Failing row contains (1, $bsn, Beste heer, uw uitkering is gewijzigd)")

        leverAan(bsn).then().statusCode(500)

        val rijen = logregels(bsn, "aanleveren-bericht")
        assertEquals(2, rijen.size, "één logregel vooraf en één uitkomst-logregel — was: $rijen")

        val logregel = rijen.single { it.uitkomst == null }
        val uitkomst = rijen.single { it.uitkomst != null }
        assertEquals("UNSET", logregel.status, "de logregel vooraf blijft staan zoals hij bevestigd is")
        assertUitkomstVan(logregel, uitkomst)
        assertEquals("java.lang.IllegalStateException", uitkomst.foutMessage)
        assertEquals(LdvFoutSamenvatting::class.java.name, uitkomst.foutType)
        assertGeenPersoonsgegevensBuitenBetrokkene(bsn, "uitkering", "Failing row")
    }

    // Zoals op de beheerpoort: geen request context, en geen filter dat de standaardwaarden zet.
    @Test
    fun `met de hand aanleveren schrijft dezelfde logregel als de aanlever-API`() {
        val viaApi = gebruik(ONTVANGER_AANLEVEREN)

        leverAan(viaApi).then().statusCode(201)

        val verwacht = logregels(viaApi, "aanleveren-bericht").single()
        leverMetDeHandAan(viaApi)

        val metDeHand = logregels(viaApi, "aanleveren-bericht").single { it.spanId != verwacht.spanId }

        assertEquals(verwacht.activiteit, metDeHand.activiteit)
        assertEquals(verwacht.subjectType, metDeHand.subjectType)
        assertEquals("UNSET", metDeHand.status)
        assertEquals(2, aantalBerichtenVoor(viaApi))
    }

    @Test
    fun `faalt met de hand aanleveren voor de ontvanger vaststaat, dan heeft de logregel toch een betrokkene`() {
        val vooraf = logregels("unknown", "aanleveren-bericht").map { it.spanId }.toSet()

        assertThrows<DomainValidationException> { leverMetDeHandAan("999993654") }

        val rij = logregels("unknown", "aanleveren-bericht").single { it.spanId !in vooraf }

        assertEquals("ERROR", rij.status)
        assertEquals("system", rij.subjectType)
    }

    @Test
    fun `is de opslag onzeker, dan zegt het spoor niet dat de handeling mislukte`() {
        val bsn = gebruik(ONTVANGER_COMMIT_ONZEKER)
        weigerBijCommit("publicatie_deliveries", sqlState = SQLSTATE_VERBINDING_WEG)

        val meldingen = vangMeldingen(Beheerhandelingen::class.java) { assertThrows<Exception> { leverMetDeHandAan(bsn) } }

        assertTrue(meldingen.any { Beheerhandelingen.NIET_AFGEROND in it && "niet zeker" in it }, "was: $meldingen")
        assertEquals("BEGONNEN", uitkomstVanLaatsteHandeling())
    }

    @Test
    fun `wijst de database de opslag af, dan zegt het spoor dat de handeling mislukte`() {
        val bsn = gebruik(ONTVANGER_COMMIT_AFGEWEZEN)
        weigerBijCommit("publicatie_deliveries", sqlState = "23514")

        assertThrows<Exception> { leverMetDeHandAan(bsn) }

        assertEquals("MISLUKT", uitkomstVanLaatsteHandeling())
    }

    @Test
    fun `faalt pas de commit van het afronden, dan telt de aanlevering, met een melding`() {
        val bsn = gebruik(ONTVANGER_GESLAAGD)
        weigerBijCommit("beheerhandelingen", sqlState = "23514", gebeurtenis = "UPDATE")

        val meldingen = vangMeldingen(Beheerhandelingen::class.java) { leverMetDeHandAan(bsn) }

        assertTrue(meldingen.any { Beheerhandelingen.NIET_AFGEROND in it }, "was: $meldingen")
        assertEquals("BEGONNEN", uitkomstVanLaatsteHandeling())
    }

    @Test
    fun `weigert het logboek, dan is met de hand aanleveren een 503 die meetelt`() {
        val bsn = gebruik(ONTVANGER_FAIL_CLOSED)
        val vooraf = LogboekMeting.geweigerdTeller(Metrics.globalRegistry).count()
        val aantal = aantalBerichtenVoor(bsn)
        weigerInserts("logboek_dataverwerkingen", voorwaarde = "true")

        val fout = assertThrows<Exception> { leverMetDeHandAan(bsn) }

        assertEquals(503, metDeHand.weigering(fout).status)
        assertEquals(vooraf + 1, LogboekMeting.geweigerdTeller(Metrics.globalRegistry).count())
        assertEquals(aantal, aantalBerichtenVoor(bsn))
        assertEquals("MISLUKT", uitkomstVanLaatsteHandeling())
    }

    /** Op een eigen thread, want op die van de test staat al een request context open. */
    private fun leverMetDeHandAan(bsn: String) {
        val alice = Beheerder("alice", setOf(Beheerrol.BEHEERDER))
        val body = """{"ontvanger": {"type": "BSN", "waarde": "$bsn"}, "onderwerp": "o", "inhoud": "i"}"""
        var fout: Throwable? = null

        // Een gewone Thread neemt de classloader van de test over; een pool-thread niet.
        val thread = Thread {
            fout = runCatching {
                assertFalse(Arc.container().requestContext().isActive)
                metDeHand.leverAan(alice, body.toByteArray())
            }.exceptionOrNull()
        }

        thread.start()
        thread.join(10_000)
        assertFalse(thread.isAlive, "de aanlevering hangt")
        fout?.let { throw it }
    }

    private fun uitkomstVanLaatsteHandeling(): String = dataSource.connection.use { connection ->
        connection.createStatement().executeQuery("SELECT uitkomst FROM beheerhandelingen ORDER BY id DESC LIMIT 1").use { rij ->
            rij.next()
            rij.getString(1)
        }
    }

    @Test
    fun `een echte rollback bij de opslag staat als ERROR-child in het logboek, zonder bericht`() {
        // Zonder QuarkusMock: de transactie, circuit breaker en exception mappers lopen mee,
        // en de database weigert de outbox-rij pas bij de commit.
        val bsn = gebruik(ONTVANGER_ROLLBACK)
        weigerInserts("publicatie_deliveries", voorwaarde = "true")

        leverAan(bsn).then().statusCode(500)

        assertEquals(0, aantalBerichtenVoor(bsn), "de transactie hoort teruggedraaid te zijn")
        val rijen = logregels(bsn, "aanleveren-bericht")
        val logregel = rijen.single { it.uitkomst == null }
        val uitkomst = rijen.single { it.uitkomst != null }
        assertUitkomstVan(logregel, uitkomst)
        assertEquals(LdvFoutSamenvatting::class.java.name, uitkomst.foutType)
        assertGeenPersoonsgegevensBuitenBetrokkene(bsn, "Logboek weigert")
    }

    @Test
    fun `een verbroken verbinding voor de commit staat als ERROR-child in het logboek`() {
        // Dezelfde SQLState als bij een weggevallen COMMIT-bevestiging, maar vóór de COMMIT:
        // er is zeker niets opgeslagen, dus de uitkomst hoort er te staan.
        val bsn = gebruik(ONTVANGER_VERBINDING_VOOR_COMMIT)
        weigerInserts("publicatie_deliveries", voorwaarde = "true", sqlState = SQLSTATE_VERBINDING_WEG)

        leverAan(bsn).then().statusCode(500)

        assertEquals(0, aantalBerichtenVoor(bsn))
        val rijen = logregels(bsn, "aanleveren-bericht")
        assertUitkomstVan(rijen.single { it.uitkomst == null }, rijen.single { it.uitkomst != null })
    }

    @Test
    fun `een commit zonder bevestiging krijgt geen ERROR-child`() {
        // De database meldt de fout pas op de COMMIT zelf. In productie is dan niet vast te
        // stellen of de transactie vastligt; "mislukt" zou te weinig kunnen registreren.
        val bsn = gebruik(ONTVANGER_COMMIT_ONZEKER)
        weigerBijCommit("publicatie_deliveries", sqlState = SQLSTATE_VERBINDING_WEG)
        var uitkomstMeldingen = emptyList<String>()

        val opslagMeldingen = vangMeldingen(Berichtaanlevering::class.java) {
            uitkomstMeldingen = vangMeldingen(MislukteUitkomst::class.java) {
                leverAan(bsn).then().statusCode(500)
            }
        }

        val rij = logregels(bsn, "aanleveren-bericht").single()
        assertNull(rij.uitkomst)
        assertEquals("UNSET", rij.status)
        // Zonder deze twee is "bewust weggelaten" niet te onderscheiden van "schrijven mislukt".
        assertTrue(
            opslagMeldingen.any { it.contains(Berichtaanlevering.OPSLAG_ONZEKER_ALERT_TOKEN) },
            "verwacht ${Berichtaanlevering.OPSLAG_ONZEKER_ALERT_TOKEN} — was: $opslagMeldingen",
        )
        assertTrue(uitkomstMeldingen.isEmpty(), "er is geen uitkomst geprobeerd — was: $uitkomstMeldingen")
    }

    @Test
    fun `een commit die de database afwijst staat als ERROR-child in het logboek`() {
        // Een uitgestelde constraint faalt ook pas op de COMMIT, maar draait zeker terug.
        val bsn = gebruik(ONTVANGER_COMMIT_AFGEWEZEN)
        weigerBijCommit("publicatie_deliveries", sqlState = "23514")

        leverAan(bsn).then().statusCode(500)

        assertEquals(0, aantalBerichtenVoor(bsn))
        val rijen = logregels(bsn, "aanleveren-bericht")
        assertUitkomstVan(rijen.single { it.uitkomst == null }, rijen.single { it.uitkomst != null })
    }

    @Test
    fun `een geslaagde aanlevering schrijft alleen de logregel vooraf`() {
        val bsn = gebruik(ONTVANGER_GESLAAGD)

        leverAan(bsn).then().statusCode(201)

        val rijen = logregels(bsn, "aanleveren-bericht")
        assertEquals(1, rijen.size, "geen uitkomst-logregel bij succes — was: $rijen")
        assertNull(rijen.single().uitkomst)
    }

    @Test
    fun `elke mislukte leverpoging staat met haar volgnummer en een ERROR-child in het logboek`() {
        val bsn = gebruik(ONTVANGER_PUBLICEREN)
        sluitAndereClaimsAf()
        val berichtId = leverAanEnGeefBerichtId(bsn)

        // max-pogingen=3 in de testconfig: de derde poging maakt de claim definitief MISLUKT.
        repeat(MAX_POGINGEN) { verwerkPoging() }

        assertEquals("MISLUKT" to MAX_POGINGEN, claimVan(berichtId))
        assertFalse(verwerker.verwerkEenClaim(), "na de laatste poging staat er niets meer open")
        val rijen = logregels(bsn, "publicatie-default")
        val pogingen = rijen.filter { it.uitkomst == null }
        assertEquals((1..MAX_POGINGEN).toList(), pogingen.map { it.poging }.sortedBy { it })

        pogingen.forEach { poging ->
            assertEquals("UNSET", poging.status)
            assertEquals(berichtId, poging.berichtId, "pogingen voor één verstrekking delen het bericht")
            val uitkomst = rijen.single { it.parentSpanId == poging.spanId && it.uitkomst != null }
            assertUitkomstVan(poging, uitkomst)
            assertEquals("NetwerkFout", uitkomst.foutMessage)
            assertEquals(LeveringMislukt::class.java.name, uitkomst.foutType)
        }

        assertGeenPersoonsgegevensBuitenBetrokkene(bsn, "127.0.0.1", "Connection refused")

        assertEquals(MAX_POGINGEN * 2, rijen.size, "per poging precies één uitkomst — was: $rijen")
    }

    @Test
    fun `een foutantwoord van de afnemer krijgt geen ERROR-child`() {
        // De afnemer kan het bericht verwerkt hebben vóór hij 503 antwoordde.
        val bsn = gebruik(ONTVANGER_FOUTANTWOORD)
        val stub = leverAanStub()
        stub.statusVoorAanroep = { 503 }
        sluitAndereClaimsAf()
        val berichtId = leverAanEnGeefBerichtId(bsn)

        verwerkPoging()

        assertEquals(1, stub.aantalAanroepen, "het verzoek moet de afnemer bereikt hebben")
        assertEquals("TE_PUBLICEREN" to 1, claimVan(berichtId), "een 503 is herstelbaar")
        val rij = logregels(bsn, "publicatie-default").single()
        assertNull(rij.uitkomst)
        assertEquals("UNSET", rij.status)
    }

    @Test
    fun `een bericht dat niet op te bouwen is wordt definitief MISLUKT, met één ERROR-child`() {
        val bsn = gebruik(ONTVANGER_OPBOUWFOUT)
        installeerFalendeBouwer("inhoud voor $bsn niet te serialiseren")
        sluitAndereClaimsAf()
        val berichtId = leverAanEnGeefBerichtId(bsn)

        verwerkPoging()

        assertEquals("MISLUKT" to 1, claimVan(berichtId))
        // Het eigenlijke doel: geen nieuwe logregel bij elke pollronde.
        assertFalse(verwerker.verwerkEenClaim(), "een terminale claim wordt niet opnieuw opgepakt")
        val rijen = logregels(bsn, "publicatie-default")
        assertEquals(2, rijen.size, "één logregel vooraf en één uitkomst — was: $rijen")
        val uitkomst = rijen.single { it.uitkomst != null }
        assertUitkomstVan(rijen.single { it.uitkomst == null }, uitkomst)
        assertEquals("SerialisatieFout", uitkomst.foutMessage)
        assertGeenPersoonsgegevensBuitenBetrokkene(bsn, "serialiseren")
    }

    @Test
    fun `een geweigerde logregel houdt de levering tegen en laat de claim openstaan`() {
        val bsn = gebruik(ONTVANGER_FAIL_CLOSED)
        val stub = leverAanStub()
        sluitAndereClaimsAf()
        val berichtId = leverAanEnGeefBerichtId(bsn)

        weigerInserts("logboek_dataverwerkingen", voorwaarde = "true")

        assertThrows<LogboekWriteException> { verwerker.verwerkEenClaim() }

        assertEquals(0, stub.aantalAanroepen, "zonder logregel mag er niets naar de afnemer gaan")
        assertEquals("TE_PUBLICEREN" to 0, claimVan(berichtId), "de claim blijft onaangeroerd openstaan")
        assertTrue(logregels(bsn, "publicatie-default").isEmpty())

        // Tegenproef: dezelfde claim bereikt de stub zodra het logboek weer schrijft. Zonder
        // dit slaagt "nul verzoeken" ook als de levering langs de stub heen ging.
        voerUit("DROP TRIGGER $WEIGER_TRIGGER ON logboek_dataverwerkingen")
        verwerkPoging()

        assertEquals(1, stub.aantalAanroepen)
    }

    // Bij een `@Logboek`-methode schrijft de wrapper pas na de methode: de wijziging staat dan al. Het pad is van de
    // aanroeper; een matrixparameter hoort niet op de werklijst te komen.
    @Test
    fun `een doorgevoerde wijziging zonder logregel staat op de werklijst, zonder tekst van de aanroeper`() {
        val bsn = gebruik(ONTVANGER_FAIL_CLOSED)
        val berichtId = leverAanEnGeefBerichtId(bsn)
        val vooraf = LogboekMeting.geweigerdTeller(Metrics.globalRegistry).count()
        weigerInserts("logboek_dataverwerkingen", voorwaarde = "true")

        wijzig(bsn).contentType("application/merge-patch+json").body("""{"gelezen": true}""")
            .patch("/api/v1/berichten/$berichtId;notitie=$bsn").then().statusCode(500)
        wijzig(bsn).delete("/api/v1/berichten/$berichtId").then().statusCode(500)

        assertEquals(
            listOf("verwijderen berichtId=$berichtId", "status wijzigen berichtId=$berichtId").map { LogboekMeting.Waarschuwing.ZONDER_LOGREGEL to it },
            gevallenVan(berichtId),
        )
        assertEquals(vooraf, LogboekMeting.geweigerdTeller(Metrics.globalRegistry).count())
    }

    @Test
    fun `een wijziging die zelf niet lukte, staat niet op de werklijst als ook het logboek faalt`() {
        val bsn = gebruik(ONTVANGER_FAIL_CLOSED)
        val berichtId = UUID.randomUUID().toString()
        weigerInserts("logboek_dataverwerkingen", voorwaarde = "true")

        wijzig(bsn).delete("/api/v1/berichten/$berichtId").then().statusCode(404)

        assertEquals(emptyList<Any>(), gevallenVan(berichtId))
    }

    private fun wijzig(bsn: String) = given().urlEncodingEnabled(false).header("X-Ontvanger", "BSN:$bsn").`when`()

    private fun gevallenVan(berichtId: String): List<Pair<LogboekMeting.Waarschuwing, String>> {
        afwijkingen.bewaar()

        return werklijst.lees(Afwijkingstatus.OPEN, 0, 100).afwijkingen.map { it.afwijking.soort to it.afwijking.betreft }.filter { berichtId in it.second }
    }

    @Test
    fun `een verloren uitkomst-logregel laat de claim-afhandeling en de volgende poging ongemoeid`() {
        val bsn = gebruik(ONTVANGER_VERLOREN_UITKOMST)
        sluitAndereClaimsAf()
        val berichtId = leverAanEnGeefBerichtId(bsn)

        weigerInserts(
            "logboek_dataverwerkingen",
            voorwaarde = "NEW.attributes->>'${ProcessingHandler.OUTCOME_ATTRIBUTE_KEY}' IS NOT NULL",
        )
        val meldingen = vangMeldingen(MislukteUitkomst::class.java) { verwerkPoging() }

        assertEquals("TE_PUBLICEREN" to 1, claimVan(berichtId), "de poging telt, de retry staat gepland")
        val eerstePoging = logregels(bsn, "publicatie-default").single()
        assertNull(eerstePoging.uitkomst, "de uitkomst-logregel is geweigerd")
        // Zonder deze melding is "geweigerd" niet te onderscheiden van "nooit geprobeerd".
        assertTrue(
            meldingen.any { it.startsWith(MislukteUitkomst.ALERT_TOKEN) && it.contains(eerstePoging.spanId) },
            "verwacht ${MislukteUitkomst.ALERT_TOKEN} met de span_id van de poging — was: $meldingen",
        )

        // Blijft er een schrijffout op de thread achter, dan faalt de volgende poging fail-closed.
        voerUit("DROP TRIGGER $WEIGER_TRIGGER ON logboek_dataverwerkingen")
        verwerkPoging()

        assertEquals("TE_PUBLICEREN" to 2, claimVan(berichtId))
        val tweedePoging = logregels(bsn, "publicatie-default").single { it.poging == 2 }
        assertTrue(logregels(bsn, "publicatie-default").any { it.parentSpanId == tweedePoging.spanId })
    }

    @Test
    fun `een interrupt tijdens de levering laat de rest van de batch onaangeroerd`() {
        val bsn = gebruik(ONTVANGER_INTERRUPT)
        val stub = leverAanStub()
        val pollThread = Thread.currentThread()
        val pollrondeVoorbij = CountDownLatch(1)
        // De afnemer onderbreekt de poll-thread terwijl die op het eerste antwoord wacht, en
        // antwoordt pas als de pollronde voorbij is: `HttpClient.send` kijkt alleen naar de vlag
        // zolang er nog geen antwoord is, dus een antwoord dat eerder komt, haalt de interrupt in.
        stub.statusVoorAanroep = { aanroep ->
            if (aanroep == 1) {
                pollThread.interrupt()
                pollrondeVoorbij.await(ANTWOORD_UITERLIJK.toMillis(), TimeUnit.MILLISECONDS)
            }

            202
        }
        sluitAndereClaimsAf()
        val berichtIds = List(3) { leverAanEnGeefBerichtId(bsn) }

        try {
            stream.pollronde()
        } finally {
            pollrondeVoorbij.countDown()
        }

        // Leest de vlag en wist hem meteen: de opruiming hoort hem niet te erven.
        val vlagBleefStaan = Thread.interrupted()

        assertTrue(vlagBleefStaan, "de interrupt-vlag hoort gezet te blijven voor de scheduler")
        assertEquals(1, stub.aantalAanroepen, "na de interrupt gaat er niets meer naar de afnemer")
        val claims = berichtIds.map { claimVan(it) }
        assertEquals(
            listOf("TE_PUBLICEREN" to 0, "TE_PUBLICEREN" to 0, "TE_PUBLICEREN" to 1),
            claims.sortedBy { it.second },
            "alleen de onderbroken claim kost een poging",
        )
        val rijen = logregels(bsn, "publicatie-default")
        assertEquals(1, rijen.size, "geen logregel voor een verstrekking die niet geprobeerd is — was: $rijen")
    }

    private fun gebruik(bsn: String): String {
        ontvanger = bsn
        return bsn
    }

    private fun assertUitkomstVan(logregel: Rij, uitkomst: Rij) {
        assertEquals(ProcessingHandler.OUTCOME_FAILED, uitkomst.uitkomst)
        assertEquals("ERROR", uitkomst.status)
        assertEquals(logregel.traceId, uitkomst.traceId, "de uitkomst hoort in dezelfde trace")
        assertEquals(logregel.spanId, uitkomst.parentSpanId, "de uitkomst hangt onder de logregel vooraf")
        assertEquals(logregel.activiteit, uitkomst.activiteit)
        assertEquals("BSN", uitkomst.subjectType)
    }

    private fun installeerFalendeOpslag(melding: String) {
        val falendeOpslag = object : BerichtOpslagService(
            repository = mockk(relaxed = true),
            bijlageRepository = mockk(relaxed = true),
            validatieService = mockk(relaxed = true),
            publicatieOutbox = mockk(relaxed = true),
            clock = java.time.Clock.systemUTC(),
        ) {
            override fun slaBerichtOp(bericht: Bericht, bijlagen: List<BijlageInvoer>): Nothing =
                throw IllegalStateException(melding)
        }

        QuarkusMock.installMockForType(falendeOpslag, BerichtOpslagService::class.java)
    }

    /**
     * Zet een antwoordende afnemer in de plaats van de gesloten poort. Een echte
     * [DownstreamClient] doet de verzending, maar met een eigen configuratie en zonder
     * OpenTelemetry: de trace-koppeling naar het uitgaande verzoek valt buiten deze tests.
     */
    private fun leverAanStub(): DownstreamHttpServer {
        val stub = DownstreamHttpServer().also { it.start() }
        afnemer = stub
        val config = mockk<PublicatieConfig> {
            every { downstreams() } returns mapOf(
                "default" to mockk<PublicatieConfig.Downstream> {
                    every { url() } returns stub.baseUrl
                    every { grantHash() } returns Optional.empty()
                },
            )
            every { client() } returns mockk {
                every { connectTimeout() } returns Duration.ofSeconds(5)
                every { requestTimeout() } returns Duration.ofSeconds(10)
            }
            every { outway() } returns mockk { every { host() } returns Optional.empty() }
        }
        val geenOpenTelemetry = mockk<Instance<OpenTelemetry>> { every { isResolvable } returns false }

        val client = DownstreamClient(config, objectMapper, geenOpenTelemetry, "test", SimpleMeterRegistry())
        stubClient = client
        QuarkusMock.installMockForType(client, DownstreamClient::class.java)

        return stub
    }

    private fun installeerFalendeBouwer(melding: String) {
        val falendeBouwer = object : CloudEventBuilder(mockk(relaxed = true)) {
            override fun bouw(bericht: Bericht, doel: Publicatiedoel, tijdstip: Instant): CloudEvent =
                throw IllegalStateException(melding)
        }

        QuarkusMock.installMockForType(falendeBouwer, CloudEventBuilder::class.java)
    }

    /** Laat [tabel] elke insert weigeren die aan [voorwaarde] voldoet; [ruimOp] haalt dit weg. */
    private fun weigerInserts(tabel: String, voorwaarde: String, sqlState: String = SQLSTATE_EIGEN_FOUT) {
        maakWeigerFunctie(sqlState)
        voerUit(
            "CREATE TRIGGER $WEIGER_TRIGGER BEFORE INSERT ON $tabel " +
                "FOR EACH ROW WHEN ($voorwaarde) EXECUTE FUNCTION $WEIGER_TRIGGER()",
        )
    }

    /**
     * Laat de COMMIT zelf falen van elke transactie die in [tabel] schrijft: een uitgestelde
     * constraint-trigger vuurt pas daar. Zo ontstaat de fout-keten van een mislukte
     * `connection.commit()` zonder de verbinding echt te verbreken.
     */
    private fun weigerBijCommit(tabel: String, sqlState: String, gebeurtenis: String = "INSERT") {
        maakWeigerFunctie(sqlState)
        voerUit(
            "CREATE CONSTRAINT TRIGGER $WEIGER_TRIGGER AFTER $gebeurtenis ON $tabel " +
                "DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION $WEIGER_TRIGGER()",
        )
    }

    private fun maakWeigerFunctie(sqlState: String) {
        voerUit(
            """
            CREATE OR REPLACE FUNCTION $WEIGER_TRIGGER() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN RAISE EXCEPTION 'Logboek weigert de schrijfactie' USING ERRCODE = '$sqlState'; END $$
            """.trimIndent(),
        )
    }

    private fun sluitAndereClaimsAf() {
        voerUit("UPDATE publicatie_deliveries SET status = 'MISLUKT' WHERE status = 'TE_PUBLICEREN'")
    }

    /** Eén poging voor de enige openstaande claim; de backoff ertussen wordt overgeslagen. */
    private fun verwerkPoging() {
        // Een minuut terug: de claim-query vergelijkt met de JVM-klok, en een database in een
        // VM kan voorlopen.
        voerUit(
            "UPDATE publicatie_deliveries SET volgende_poging = now() - interval '1 minute' " +
                "WHERE status = 'TE_PUBLICEREN'",
        )

        assertTrue(verwerker.verwerkEenClaim(), "er moet een claim klaarstaan")
    }

    private fun claimVan(berichtId: String): Pair<String, Int> = dataSource.connection.use { connection ->
        connection.prepareStatement(
            """
            SELECT d.status, d.pogingen
              FROM publicatie_deliveries d
              JOIN berichten b ON b.id = d.bericht_db_id
             WHERE b.bericht_id = CAST(? AS uuid)
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, berichtId)

            statement.executeQuery().use { resultaat ->
                assertTrue(resultaat.next(), "claim voor bericht $berichtId ontbreekt")
                resultaat.getString("status") to resultaat.getInt("pogingen")
            }
        }
    }

    private fun voerUit(sql: String) {
        dataSource.connection.use { connection ->
            connection.createStatement().use { it.execute(sql) }
        }
    }

    /**
     * Persoonsgegevens mogen alleen in de betrokkene-velden staan. Controleert de hele
     * attributen-JSON van elke rij van [bsn] op [verboden] fragmenten.
     */
    private fun assertGeenPersoonsgegevensBuitenBetrokkene(bsn: String, vararg verboden: String) {
        val rijen = dataSource.connection.use { connection ->
            connection.prepareStatement(
                "SELECT (attributes - 'dpl.core.data_subject_id')::text AS attributen " +
                    "FROM logboek_dataverwerkingen WHERE attributes->>'dpl.core.data_subject_id' = ?",
            ).use { statement ->
                statement.setString(1, bsn)

                statement.executeQuery().use { resultaat ->
                    buildList { while (resultaat.next()) add(resultaat.getString("attributen")) }
                }
            }
        }

        assertTrue(rijen.isNotEmpty(), "geen rijen voor de betrokkene gevonden")

        rijen.forEach { attributen ->
            assertFalse(attributen.contains(bsn), "BSN buiten dpl.core.data_subject_id: $attributen")
            verboden.forEach { fragment ->
                assertFalse(attributen.contains(fragment), "'$fragment' hoort niet in het logboek: $attributen")
            }
        }
    }

    private fun aantalBerichtenVoor(bsn: String): Int = dataSource.connection.use { connection ->
        connection.prepareStatement("SELECT count(*) FROM berichten WHERE ontvanger_waarde = ?").use { statement ->
            statement.setString(1, bsn)

            statement.executeQuery().use { resultaat ->
                resultaat.next()
                resultaat.getInt(1)
            }
        }
    }

    /** De meldingen van [bron] tijdens [actie], geformatteerd. */
    private fun vangMeldingen(bron: Class<*>, actie: () -> Unit): List<String> {
        val meldingen = mutableListOf<String>()
        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                // In Quarkus is de message een printf-patroon; de waarden staan in de parameters.
                meldingen.add((listOf(record.message) + record.parameters.orEmpty().map { it.toString() }).joinToString(" "))
            }

            override fun flush() = Unit

            override fun close() = Unit
        }
        val logger = Logger.getLogger(bron.name)
        logger.addHandler(handler)

        try {
            actie()
        } finally {
            logger.removeHandler(handler)
        }

        return meldingen
    }

    private fun leverAan(bsn: String) = given()
        .contentType(ContentType.JSON)
        .body(
            """
            {
              "afzender": "00000001003214345000",
              "ontvanger": { "type": "BSN", "waarde": "$bsn" },
              "onderwerp": "LDV-uitkomsttest",
              "inhoud": "Inhoud"
            }
            """.trimIndent(),
        )
        .post("/api/v1/aanleveringen")

    private fun leverAanEnGeefBerichtId(bsn: String): String =
        leverAan(bsn).then().statusCode(201).extract().path("berichtId")

    private data class Rij(
        val traceId: String,
        val spanId: String,
        val parentSpanId: String?,
        val status: String,
        val activiteit: String?,
        val subjectType: String?,
        val uitkomst: String?,
        val foutMessage: String?,
        val foutType: String?,
        val poging: Int?,
        val berichtId: String?,
    )

    private fun logregels(bsn: String, naam: String): List<Rij> = dataSource.connection.use { connection ->
        connection.prepareStatement(
            """
            SELECT trace_id, span_id, parent_span_id, status,
                   attributes->>'dpl.core.processing_activity_id' AS activiteit,
                   attributes->>'dpl.core.data_subject_id_type' AS subject_type,
                   attributes->>'${ProcessingHandler.OUTCOME_ATTRIBUTE_KEY}' AS uitkomst,
                   attributes->>'exception.message' AS fout_message,
                   attributes->>'exception.type' AS fout_type,
                   attributes->>'publicatie.poging' AS poging,
                   attributes->>'publicatie.bericht_id' AS bericht_id
              FROM logboek_dataverwerkingen
             WHERE attributes->>'dpl.core.data_subject_id' = ? AND name = ?
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, bsn)
            statement.setString(2, naam)

            statement.executeQuery().use { resultaat ->
                buildList {
                    while (resultaat.next()) {
                        add(
                            Rij(
                                traceId = resultaat.getString("trace_id"),
                                spanId = resultaat.getString("span_id"),
                                parentSpanId = resultaat.getString("parent_span_id"),
                                status = resultaat.getString("status"),
                                activiteit = resultaat.getString("activiteit"),
                                subjectType = resultaat.getString("subject_type"),
                                uitkomst = resultaat.getString("uitkomst"),
                                foutMessage = resultaat.getString("fout_message"),
                                foutType = resultaat.getString("fout_type"),
                                poging = resultaat.getString("poging")?.toInt(),
                                berichtId = resultaat.getString("bericht_id"),
                            ),
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val MAX_POGINGEN = 3
        const val WEIGER_TRIGGER = "ldv_test_weiger"

        /** Vangnet: blijft de interrupt uit, dan faalt de test op zijn asserties in plaats van te hangen. */
        val ANTWOORD_UITERLIJK: Duration = Duration.ofSeconds(10)

        /** De SQLState van een kale `RAISE EXCEPTION`. */
        const val SQLSTATE_EIGEN_FOUT = "P0001"
        const val SQLSTATE_VERBINDING_WEG = "08006"

        // Geldige BSN's (elfproef), alleen in deze test gebruikt.
        const val ONTVANGER_AANLEVEREN = "111222333"
        const val ONTVANGER_GESLAAGD = "123456782"
        const val ONTVANGER_PUBLICEREN = "100000009"
        const val ONTVANGER_FAIL_CLOSED = "100000010"
        const val ONTVANGER_VERLOREN_UITKOMST = "100000022"
        const val ONTVANGER_ROLLBACK = "100000034"
        const val ONTVANGER_VERBINDING_VOOR_COMMIT = "100000046"
        const val ONTVANGER_COMMIT_ONZEKER = "100000058"
        const val ONTVANGER_COMMIT_AFGEWEZEN = "100000071"
        const val ONTVANGER_FOUTANTWOORD = "100000083"
        const val ONTVANGER_OPBOUWFOUT = "100000095"
        const val ONTVANGER_INTERRUPT = "100000101"
    }
}
