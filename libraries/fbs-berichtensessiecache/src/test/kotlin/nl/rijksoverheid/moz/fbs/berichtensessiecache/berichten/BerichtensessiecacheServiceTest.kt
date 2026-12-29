package nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten

import com.fasterxml.jackson.core.JsonParseException
import com.fasterxml.jackson.core.JsonProcessingException
import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.smallrye.mutiny.Uni
import io.vertx.core.impl.NoStackTraceThrowable
import jakarta.ws.rs.ProcessingException
import nl.rijksoverheid.moz.fbs.berichtensessiecache.SessiecacheMeting
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnAggregatieBulkhead
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnBericht
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnBerichtenResponse
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnCircuitBreaker
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnFault
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnPaginaLezer
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.IngeschrevenMagazijn
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnClient
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnClientFactory
import nl.rijksoverheid.moz.fbs.berichtensessiecache.magazijn.MagazijnResolver
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.SessieRegister
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.common.profiel.ProfielServiceFoutException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import jakarta.ws.rs.WebApplicationException
import java.time.Duration
import java.time.Instant
import java.util.UUID

// @QuarkusTest zodat MockK-based unit-coverage in jacoco-quarkus.exec terechtkomt
// (quarkus-jacoco telt alleen @QuarkusTest-paden mee).
@QuarkusTest
@TestProfile(MockedDependenciesProfile::class)
class BerichtensessiecacheServiceTest {

    private val berichtenCache = mockk<BerichtenCache>()
    private val clientFactory = mockk<MagazijnClientFactory>()
    private val limieten = object : BerichtLimieten {
        override fun maxBijlagen() = 100
        override fun maxBijlageNaamLengte() = 255
    }
    private val validator = BerichtValidator(limieten)
    private val resolver = mockk<MagazijnResolver>(relaxed = true)
    private val ontvanger = Bsn("999993653")
    // Standaard loopt er een sessie, dus ruimt niets op; het kruisen met uitloggen heeft eigen tests.
    // De ontvanger zelf en niet `any()`: MockK bouwt voor `any()` een Bsn zonder waarde.
    private val sessies = mockk<SessieRegister>().also {
        every { it.ruimOpZonderSessie(ontvanger) } returns Uni.createFrom().item(false)
        every { it.markeerVoorVeeg(ontvanger) } returns Uni.createFrom().item(Unit)
        // Pas gevraagd als een ronde haar lock kwijt is; standaard omdat de laatste sessie eindigde.
        every { it.heeftSessieGestartVoor(ontvanger, any()) } returns Uni.createFrom().item(false)
        every { it.nu() } returns Uni.createFrom().item(Instant.now())
    }
    // Echte (kleine) instances: het concurrency-bulkhead + circuit breaker bevatten geen externe
    // afhankelijkheden, dus geen mock nodig. Drempel 3 / 30s = de prod-defaults.
    private val testBulkhead = MagazijnAggregatieBulkhead(maxConcurrent = 20, maxParallelPerRonde = 20, maxWachttijdMs = 15000L)
    private val testBreaker = MagazijnCircuitBreaker(drempel = 3, openSeconds = 30L)
    // Korte timeouts in unit-tests: outer (3s) > inner (2s) zodat de cross-check
    // groen blijft maar tests niet wachten op het volledige prod-budget.
    private val service = BerichtensessiecacheService(
        berichtenCache,
        clientFactory,
        validator,
        resolver,
        innerTimeoutSeconds = 2L,
        outerAwaitSeconds = 3L,
        paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
        magazijnQueryTimeoutSeconds = 10L,
        magazijnReadTimeoutMs = 12000L,
        cacheAwaitTimeoutSeconds = 5L,
        bulkhead = testBulkhead,
        circuitBreaker = testBreaker,
        sessies = sessies,
        aggregationLockTtl = LOCK_TTL,
    ).also { it.valideerTimeouts() }

    private val cacheKey = BerichtenCache.cacheKey(ontvanger)

    companion object {
        const val ALERT_OPRUIMEN = "[ALERT opruimen_na_schrijven]"
        val LOCK_TTL: Duration = Duration.ofMinutes(2)

        @JvmStatic
        fun mappenPerLevering(): List<Arguments> = listOf(
            Arguments.of("niets geleverd", emptyList<String?>(), emptyList<MapTelling>()),
            Arguments.of("alleen Postvak IN", listOf(null, null), emptyList<MapTelling>()),
            Arguments.of("een map", listOf("Belasting"), listOf(MapTelling("Belasting", 1))),
            Arguments.of(
                "duplicaten, hoofdletters en Postvak IN door elkaar",
                listOf("Zaken", null, "Belasting", "Zaken", "belasting", "Archief"),
                listOf(
                    MapTelling("Archief", 1),
                    MapTelling("Belasting", 1),
                    MapTelling("Zaken", 2),
                    MapTelling("belasting", 1),
                ),
            ),
        )
    }

    @Test
    fun `getBerichten retourneert lege pagina bij null cache-result`() {
        every { berichtenCache.getPage(cacheKey, 0, 20, null, ontvanger, null) } returns Uni.createFrom().nullItem()

        val result = service.getBerichten(0, 20, ontvanger, null, null).await().indefinitely()

        assertEquals(0, result.berichten.size)
        assertEquals(0, result.page)
        assertEquals(20, result.pageSize)
        assertEquals(0L, result.totalElements)
    }

    @Test
    fun `getBerichten delegeert correct naar cache met afzender`() {
        val expectedPage = BerichtenPagina(emptyList(), 0, 20, 0L, 0)
        every { berichtenCache.getPage(cacheKey, 0, 20, "afzender-123", ontvanger, null) } returns Uni.createFrom().item(expectedPage)

        val result = service.getBerichten(0, 20, ontvanger, "afzender-123", null).await().indefinitely()

        assertEquals(expectedPage, result)
        verify { berichtenCache.getPage(cacheKey, 0, 20, "afzender-123", ontvanger, null) }
    }

    @Test
    fun `getBerichten delegeert map-filter door naar cache`() {
        val expectedPage = BerichtenPagina(emptyList(), 0, 20, 0L, 0)
        every { berichtenCache.getPage(cacheKey, 0, 20, null, ontvanger, "werk") } returns Uni.createFrom().item(expectedPage)

        val result = service.getBerichten(0, 20, ontvanger, null, "werk").await().indefinitely()

        assertEquals(expectedPage, result)
        verify { berichtenCache.getPage(cacheKey, 0, 20, null, ontvanger, "werk") }
    }

    @Test
    fun `getBerichten retourneert cache-resultaat wanneer aanwezig`() {
        val bericht = testBericht()
        val expectedPage = BerichtenPagina(listOf(bericht.toSamenvatting()), 0, 20, 1L, 1)
        every { berichtenCache.getPage(cacheKey, 0, 20, null, ontvanger) } returns Uni.createFrom().item(expectedPage)

        val result = service.getBerichten(0, 20, ontvanger, null, null).await().indefinitely()

        assertEquals(1, result.berichten.size)
        assertEquals(bericht.berichtId, result.berichten[0].berichtId)
    }

    @Test
    fun `haalBerichtenOp gooit 409 als lock niet verkregen`() {
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(false)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(409, ex.response.status)
    }

    @Test
    fun `lege resolver-set leidt tot OPHALEN_GEREED met totaal 0`() {
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(emptySet<String>())
        every { clientFactory.getAllMagazijnen() } returns emptyMap()
        every { berichtenCache.slaRondeOp(cacheKey, emptyList(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(5))

        assertEquals(1, events.size)
        val gereed = assertInstanceOf(OphalenGereed::class.java, events[0])

        assertEquals(0, gereed.totaalBerichten)
        assertEquals(0, gereed.totaalMagazijnen)
        verify { berichtenCache.slaRondeOp(cacheKey, emptyList(), any(), any()) }
    }

    @Test
    fun `een ronde zonder magazijnen die kruist met het einde van de laatste sessie eindigt zonder GEREED`() {
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(emptySet<String>())
        every { clientFactory.getAllMagazijnen() } returns emptyMap()
        every { berichtenCache.slaRondeOp(cacheKey, emptyList(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { sessies.ruimOpZonderSessie(ontvanger) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(5))

        assertEquals(emptyList<MagazijnEvent>(), events)
    }

    @ParameterizedTest(name = "opgeruimd={0}")
    @ValueSource(booleans = [false, true])
    fun `na het opslaan van een ronde volgt de opruimcontrole, en alleen zonder opruiming een GEREED`(opgeruimd: Boolean) {
        val client = mockk<MagazijnClient>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { sessies.ruimOpZonderSessie(ontvanger) } returns Uni.createFrom().item(opgeruimd)

        val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        assertEquals(if (opgeruimd) 0 else 1, events.filterIsInstance<OphalenGereed>().size, "Events: $events")
        assertTrue(events.filterIsInstance<OphalenFout>().isEmpty(), "Events: $events")
        io.mockk.verifyOrder {
            berichtenCache.slaRondeOp(cacheKey, any(), any(), any())
            sessies.ruimOpZonderSessie(ontvanger)
        }
    }

    @ParameterizedTest(name = "magazijnen={0}")
    @ValueSource(booleans = [false, true])
    fun `een mislukte opruimcontrole na een opgeslagen ronde markeert voor de veeg en meldt dat niet als opslagfout`(metMagazijn: Boolean) {
        // De ronde staat al opgeslagen en de lock is vrij; een FOUT-status zou nu de ronde van een
        // ander kunnen overschrijven. Of de laatste sessie intussen eindigde, beslist de veegtaak.
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(if (metMagazijn) setOf("magazijn-a") else emptySet())
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { sessies.ruimOpZonderSessie(ontvanger) } returns Uni.createFrom().failure(RuntimeException("Redis weg"))

        val regels = vangLog {
            val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

            assertEquals(1, events.filterIsInstance<OphalenGereed>().size, "Events: $events")
            assertTrue(events.filterIsInstance<OphalenFout>().isEmpty(), "Events: $events")
        }

        verify(exactly = 1) { sessies.markeerVoorVeeg(ontvanger) }
        verify(exactly = 0) { berichtenCache.sluitRondeAf(any(), any(), any()) }
        assertTrue(regels.any { it.contains("Opruimen zonder lopende sessie mislukt") }, "Log: $regels")
        assertTrue(regels.none { it.contains("Fout bij opslaan") || it.contains("Store-fout") }, "Log: $regels")
    }

    @ParameterizedTest(name = "magazijnen={0}")
    @ValueSource(booleans = [false, true])
    fun `een ronde die de lock kwijt is na de laatste uitlog eindigt stil, zonder opruimcontrole`(metMagazijn: Boolean) {
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(if (metMagazijn) setOf("magazijn-a") else emptySet())
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(false)

        val regels = vangLog {
            val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

            assertTrue(events.none { it is OphalenGereed || it is OphalenFout }, "Events: $events")
        }

        verify(exactly = 1) { sessies.heeftSessieGestartVoor(ontvanger, any()) }
        verify(exactly = 0) { sessies.ruimOpZonderSessie(ontvanger) }
        verify(exactly = 0) { berichtenCache.sluitRondeAf(any(), any(), any()) }
        assertEquals(1, regels.count { it.contains("doordat de laatste sessie eindigde") }, "Log: $regels")
        assertTrue(regels.none { it.contains("aggregation-lock-ttl") }, "Log: $regels")
    }

    /**
     * Een lopende sessie, of niet vast te stellen of er een loopt: beide melden dat niets bewaard is.
     * Niet vast te stellen is zowel een controle die faalt als een klok van het register die niet antwoordt.
     */
    @ParameterizedTest(name = "magazijnen={0}, faalt={1}")
    @CsvSource("false, niets", "true, niets", "false, controle", "true, controle", "false, klok", "true, klok")
    fun `een ronde die de lock kwijt is terwijl de sessie loopt meldt dat haar resultaten niet bewaard zijn`(
        metMagazijn: Boolean,
        faalt: String,
    ) {
        val client = mockk<MagazijnClient>()
        val redisWeg = RuntimeException("Redis weg")

        stubAggregatie(client)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(if (metMagazijn) setOf("magazijn-a") else emptySet())
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(false)
        every { sessies.heeftSessieGestartVoor(ontvanger, any()) } returns
            if (faalt == "controle") Uni.createFrom().failure(redisWeg) else Uni.createFrom().item(true)

        if (faalt == "klok") every { sessies.nu() } returns Uni.createFrom().failure(redisWeg)

        val regels = vangLog {
            val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))
            val fout = assertInstanceOf(OphalenFout::class.java, events.last(), "Events: $events")

            assertEquals(
                if (metMagazijn) OphalenMisluktNaBevraging::class else OphalenMisluktVoorBevraging::class,
                fout::class,
                "Events: $events",
            )
            assertTrue(events.none { it is OphalenGereed }, "Events: $events")
        }

        val melding = regels.single { it.contains("aggregation-lock-ttl") }

        assertTrue(melding.contains(LOCK_TTL.toString()), melding)
        assertFalse(melding.contains(ontvanger.waarde), "de BSN hoort niet in de applicatielog: $melding")
        verify(exactly = 0) { sessies.ruimOpZonderSessie(ontvanger) }
        verify(exactly = 0) { berichtenCache.sluitRondeAf(any(), any(), any()) }
    }

    @Test
    fun `de sessiecontrole na een verloren lock rekent met de klok van het register, niet met die van de pod`() {
        // Een register-klok die een jaar voorloopt. Met de klok van de pod zou elke sessie pas ná de
        // ronde lijken te beginnen, en de ronde eindigt dan stil terwijl de gebruiker nog ingelogd is.
        val registerNu = Instant.now().plus(Duration.ofDays(365))
        val moment = slot<Instant>()
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(false)
        every { sessies.nu() } returns Uni.createFrom().item(registerNu)
        every { sessies.heeftSessieGestartVoor(ontvanger, capture(moment)) } returns Uni.createFrom().item(true)
        val voor = System.nanoTime()

        val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        val rondeDuurde = Duration.ofNanos(System.nanoTime() - voor)

        assertInstanceOf(OphalenMisluktNaBevraging::class.java, events.last(), "Events: $events")
        // Het begin van de ronde op de klok van het register: hooguit haar duur vóór "nu", nooit erna.
        assertTrue(moment.captured <= registerNu, "Moment na de register-tijd: ${moment.captured}")
        assertTrue(moment.captured >= registerNu.minus(rondeDuurde), "Moment niet op de register-klok: ${moment.captured}")
    }

    @Test
    fun `een ronde die haar lock kwijt is voordat ze de magazijnen bevraagt, bevraagt er geen en eindigt zonder slotevent`() {
        // De laatste sessie eindigde terwijl de voorkeuren werden opgehaald; het opruimen nam de lock
        // mee. Opslaan kan de ronde dan toch niet, en een magazijn hoort de ontvanger niet meer te zien.
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(false)

        val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        assertEquals(emptyList<MagazijnEvent>(), events)
        verify(exactly = 0) { client.getBerichten(any(), any(), any(), any()) }
        verify(exactly = 0) { berichtenCache.slaRondeOp(any(), any(), any(), any()) }
        verify(exactly = 0) { berichtenCache.sluitRondeAf(any(), any(), any()) }
    }

    @Test
    fun `een trage opruimcontrole na een geslaagde opslag zonder magazijnen telt niet als opslagfout`() {
        // Opslaan en de controle erna hebben elk hun eigen timeout; samen mogen ze langer duren.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(emptySet<String>())
        every { clientFactory.getAllMagazijnen() } returns emptyMap()
        every { berichtenCache.slaRondeOp(cacheKey, emptyList(), any(), any()) } returns
            Uni.createFrom().item(true).onItem().delayIt().by(Duration.ofSeconds(3))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(false)
        every { sessies.ruimOpZonderSessie(ontvanger) } returns
            Uni.createFrom().item(false).onItem().delayIt().by(Duration.ofSeconds(3))

        val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(20))

        assertInstanceOf(OphalenGereed::class.java, events.single(), "Events: $events")
        verify(exactly = 0) { berichtenCache.sluitRondeAf(any(), any(), any()) }
    }

    @Test
    fun `een opslag zonder magazijnen zonder antwoord, waarna de lock al weg is, krijgt toch de opruimcontrole`() {
        // Het opslaan kan in Redis gelukt zijn terwijl het antwoord uitbleef: dan gaf het de lock al
        // vrij. Liep er geen sessie meer, dan blijft de status anders staan zonder dat de veegtaak hem kent.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(emptySet<String>())
        every { clientFactory.getAllMagazijnen() } returns emptyMap()
        every { berichtenCache.slaRondeOp(cacheKey, emptyList(), any(), any()) } returns Uni.createFrom().nothing()
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(false)
        every { sessies.ruimOpZonderSessie(ontvanger) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(20))

        assertInstanceOf(OphalenMisluktVoorBevraging::class.java, events.single(), "Events: $events")
        verify(exactly = 1) { sessies.ruimOpZonderSessie(ontvanger) }
    }

    @Test
    fun `een ronde gebruikt één eigen token voor de lock en elke schrijfactie daarna`() {
        val client = mockk<MagazijnClient>()
        val tokens = mutableListOf<String>()

        stubAggregatie(client)
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), capture(tokens)) } returns Uni.createFrom().item(true)
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), capture(tokens)) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), capture(tokens)) } returns Uni.createFrom().item(true)
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())

        service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))
        service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        assertEquals(6, tokens.size, "Tokens: $tokens")
        assertEquals(1, tokens.take(3).toSet().size, "Eén token per ronde: $tokens")
        assertEquals(1, tokens.drop(3).toSet().size, "Eén token per ronde: $tokens")
        assertNotEquals(tokens.first(), tokens.last(), "Elke ronde een eigen token")
    }

    @ParameterizedTest(name = "opruimen faalt={0}")
    @ValueSource(booleans = [false, true])
    fun `na de FOUT-status van een mislukte ronde volgt de opruimcontrole, zonder de melding te veranderen`(opruimenFaalt: Boolean) {
        val client = mockk<MagazijnClient>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().failure(RuntimeException("Redis store down"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { sessies.ruimOpZonderSessie(ontvanger) } returns
            if (opruimenFaalt) Uni.createFrom().failure(RuntimeException("Redis weg")) else Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        assertEquals(1, events.filterIsInstance<OphalenMisluktNaBevraging>().size, "Events: $events")
        io.mockk.verifyOrder {
            berichtenCache.sluitRondeAf(cacheKey, match { it.status == OphalenStatus.FOUT }, any())
            sessies.ruimOpZonderSessie(ontvanger)
        }
    }

    @ParameterizedTest(name = "opruimen faalt={0}")
    @ValueSource(booleans = [false, true])
    fun `na de FOUT-status bij een resolverfout volgt de opruimcontrole, zonder de fout te veranderen`(opruimenFaalt: Boolean) {
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().failure(ProfielServiceFoutException.upstreamError(500))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { sessies.ruimOpZonderSessie(ontvanger) } returns
            if (opruimenFaalt) Uni.createFrom().failure(RuntimeException("Redis weg")) else Uni.createFrom().item(true)

        assertThrows<ProfielServiceFoutException> { service.haalBerichtenOp(ontvanger) }

        io.mockk.verifyOrder {
            berichtenCache.sluitRondeAf(cacheKey, match { it.status == OphalenStatus.FOUT }, any())
            sessies.ruimOpZonderSessie(ontvanger)
        }
    }

    @Test
    fun `een FOUT-status die niet geschreven kon worden, krijgt geen opruimcontrole`() {
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().failure(ProfielServiceFoutException.upstreamError(500))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().failure(RuntimeException("Redis weg"))

        assertThrows<ProfielServiceFoutException> { service.haalBerichtenOp(ontvanger) }

        verify(exactly = 0) { sessies.ruimOpZonderSessie(ontvanger) }
    }

    @ParameterizedTest(name = "opruimen faalt={0}")
    @ValueSource(booleans = [false, true])
    fun `verwijderen volgt met de opruimcontrole en slaagt ook als die faalt`(opruimenFaalt: Boolean) {
        val sleutel = BerichtSleutel("magazijn-a", UUID.randomUUID())
        every { berichtenCache.delete(sleutel, ontvanger) } returns Uni.createFrom().voidItem()
        every { sessies.ruimOpZonderSessie(ontvanger) } returns
            if (opruimenFaalt) Uni.createFrom().failure(RuntimeException("Redis weg")) else Uni.createFrom().item(true)

        service.verwijderBericht(sleutel, ontvanger).await().atMost(Duration.ofSeconds(5))

        io.mockk.verifyOrder {
            berichtenCache.delete(sleutel, ontvanger)
            sessies.ruimOpZonderSessie(ontvanger)
        }
    }

    @Test
    fun `een mislukt opruimen na verwijderen markeert de ontvanger voor de veegtaak`() {
        val sleutel = BerichtSleutel("magazijn-a", UUID.randomUUID())
        every { berichtenCache.delete(sleutel, ontvanger) } returns Uni.createFrom().voidItem()
        every { sessies.ruimOpZonderSessie(ontvanger) } returns Uni.createFrom().failure(RuntimeException("Redis weg"))

        val regels = vangLog { service.verwijderBericht(sleutel, ontvanger).await().atMost(Duration.ofSeconds(5)) }

        io.mockk.verifyOrder {
            sessies.ruimOpZonderSessie(ontvanger)
            sessies.markeerVoorVeeg(ontvanger)
        }
        assertTrue(regels.any { it.contains("de veegtaak ruimt het op") }, "Log: $regels")
        assertTrue(regels.none { it.contains(ALERT_OPRUIMEN) }, "Log: $regels")
    }

    @Test
    fun `faalt ook het markeren, dan volgt een alert zonder ontvanger en slaagt het verwijderen`() {
        val sleutel = BerichtSleutel("magazijn-a", UUID.randomUUID())
        every { berichtenCache.delete(sleutel, ontvanger) } returns Uni.createFrom().voidItem()
        every { sessies.ruimOpZonderSessie(ontvanger) } returns Uni.createFrom().failure(RuntimeException("Redis weg"))
        every { sessies.markeerVoorVeeg(ontvanger) } returns Uni.createFrom().failure(RuntimeException("Redis nog steeds weg"))

        val regels = vangLog { service.verwijderBericht(sleutel, ontvanger).await().atMost(Duration.ofSeconds(5)) }

        val alert = regels.single { it.contains(ALERT_OPRUIMEN) }
        assertFalse(alert.contains(ontvanger.waarde), "de BSN hoort niet in de log: $alert")
        assertFalse(alert.contains(cacheKey), "de cacheKey hoort niet in de log: $alert")
    }

    @Test
    fun `een mislukt opruimen na een mislukte ronde markeert de ontvanger voor de veegtaak`() {
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().failure(ProfielServiceFoutException.upstreamError(500))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { sessies.ruimOpZonderSessie(ontvanger) } returns Uni.createFrom().failure(RuntimeException("Redis weg"))

        assertThrows<ProfielServiceFoutException> { service.haalBerichtenOp(ontvanger) }

        verify(exactly = 1) { sessies.markeerVoorVeeg(ontvanger) }
    }

    private fun vangLog(blok: () -> Unit): List<String> {
        val regels = java.util.concurrent.CopyOnWriteArrayList<String>()
        val logger = java.util.logging.Logger.getLogger(BerichtensessiecacheService::class.java.name)
        val vanger = object : java.util.logging.Handler() {
            override fun publish(record: java.util.logging.LogRecord) {
                regels += String.format(record.message, *(record.parameters ?: emptyArray())) + record.thrown?.stackTraceToString().orEmpty()
            }

            override fun flush() = Unit

            override fun close() = Unit
        }

        val meting = SimpleMeterRegistry()

        logger.addHandler(vanger)
        Metrics.globalRegistry.add(meting)

        try {
            blok()
        } finally {
            logger.removeHandler(vanger)
            Metrics.globalRegistry.remove(meting)
        }

        // Elke alertregel telt één keer mee.
        val geteld = meting.find("fbs.logboek.waarschuwing").tag("code", SessiecacheMeting.OPRUIMEN_NA_SCHRIJVEN).counter()?.count() ?: 0.0

        org.junit.jupiter.api.Assertions.assertEquals(
            regels.count { it.contains("[ALERT opruimen_na_schrijven]") }.toDouble(),
            geteld,
            "alertregels en teller lopen uiteen",
        )

        return regels
    }

    @Test
    fun `ProfielServiceFoutException uit resolver propageert en zet FOUT-status`() {
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns
            Uni.createFrom().failure(ProfielServiceFoutException.upstreamError(500))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        // haalBerichtenOp gooit de fout synchroon omdat resolver.resolve().await() blokkeert.
        assertThrows<ProfielServiceFoutException> {
            service.haalBerichtenOp(ontvanger)
        }

        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `een storing bij de voorkeurenbron laat de gecachte berichten ongemoeid`() {
        // Tegen een échte (in-memory) cache in plaats van een mock: de belofte is dat de
        // gecachte berichten er ná de storing nog staan, niet dat een bepaalde methode niet is
        // aangeroepen. Een toekomstig foutpad dat de berichten via een ánder mechanisme
        // kwijtraakt, valt hier wél door de mand.
        val cache = MockBerichtenCache()
        val storendeResolver = mockk<MagazijnResolver>()
        val dienst = BerichtensessiecacheService(
            cache,
            clientFactory,
            validator,
            storendeResolver,
            innerTimeoutSeconds = 2L,
            outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = testBulkhead,
            circuitBreaker = testBreaker,
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        ).also { it.valideerTimeouts() }

        val eerderBericht = Bericht(
            berichtId = UUID.randomUUID(),
            afzender = "00000001003214345000",
            afzenderNaam = "Belastingdienst",
            ontvanger = ontvanger,
            onderwerp = "Eerder opgehaald bericht",
            publicatietijdstip = Instant.parse("2026-03-10T10:00:00Z"),
            magazijnId = "00000001003214345000",
            aantalBijlagen = 0,
        )

        cache.store(cacheKey, listOf(eerderBericht)).await().indefinitely()
        cache.storeAggregationStatus(cacheKey, AggregationStatus(status = OphalenStatus.GEREED)).await().indefinitely()

        every { storendeResolver.resolve(ontvanger) } returns
            Uni.createFrom().failure(ProfielServiceFoutException.upstreamError(404))

        assertThrows<ProfielServiceFoutException> {
            dienst.haalBerichtenOp(ontvanger)
        }

        val pagina = cache.getPage(cacheKey, page = 0, pageSize = 20).await().indefinitely()

        assertEquals(1, pagina?.berichten?.size, "het eerder opgehaalde bericht moet er nog staan")
        assertEquals(eerderBericht.berichtId, pagina?.berichten?.first()?.berichtId)
    }

    @Test
    fun `resolver levert onbekende magazijn-ID werpt IllegalArgumentException en zet FOUT-status`() {
        // Hard falen ipv stil leeg-degraderen; cleanup vóór throw voorkomt lock-TTL-hang.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("ghost-magazijn"))
        every { clientFactory.getAllMagazijnen() } returns emptyMap()
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<IllegalArgumentException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertTrue(ex.message!!.contains("ghost-magazijn"), "Was: ${ex.message}")
        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `onverwachte RuntimeException uit resolver levert 500 (niet 503) en zet FOUT-status`() {
        // Eigen-bug → 500 (geen Retry-After); 503 zou client onnodig laten retryen.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns
            Uni.createFrom().failure(IllegalStateException("interne bug"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(500, ex.response.status)
        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `valideerTimeouts werpt IllegalArgumentException als outer gelijk is aan inner`() {
        // Outer == inner = race → niet-deterministische fout-classificatie. Fail-fast in startup.
        val mis = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 2L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = testBulkhead,
            circuitBreaker = testBreaker,
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        )

        val ex = assertThrows<IllegalArgumentException> { mis.valideerTimeouts() }

        assertTrue(ex.message!!.contains("outer-await-seconds"), "Was: ${ex.message}")
        assertTrue(ex.message!!.contains("inner-timeout-seconds"), "Was: ${ex.message}")
    }

    @Test
    fun `valideerTimeouts werpt IllegalArgumentException als outer kleiner is dan inner`() {
        val mis = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 5L, outerAwaitSeconds = 2L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = testBulkhead,
            circuitBreaker = testBreaker,
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        )

        val ex = assertThrows<IllegalArgumentException> { mis.valideerTimeouts() }

        assertTrue(ex.message!!.contains("outer-await-seconds"), "Was: ${ex.message}")
    }

    @Test
    fun `valideerTimeouts werpt IllegalArgumentException als read-timeout niet strikt groter is dan query-timeout`() {
        // De socket-read-timeout MOET het query-timeout-budget overschrijden, anders kapt de
        // socket een nog-lopende magazijn-call af vóór de Mutiny ifNoItem en krijgt de client
        // een ruwe client-fout i.p.v. een TIMEOUT-event. read=10000ms == query=10s×1000 is niet
        // strikt groter en moet de boot laten falen (pin op de `>`-grens, geen `>=`).
        val mis = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 10_000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = testBulkhead,
            circuitBreaker = testBreaker,
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        )

        val ex = assertThrows<IllegalArgumentException> { mis.valideerTimeouts() }

        assertTrue(ex.message!!.contains("read-timeout-ms"), "Was: ${ex.message}")
        assertTrue(ex.message!!.contains("magazijn-query-timeout-seconds"), "Was: ${ex.message}")
    }

    @Test
    fun `valideerTimeouts werpt IllegalArgumentException als inner-timeout 0 is`() {
        // 0/negatief schakelt de bescherming stil uit (Mutiny atMost(ZERO) = onbegrensd wachten).
        val mis = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 0L, outerAwaitSeconds = 25L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = testBulkhead,
            circuitBreaker = testBreaker,
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        )

        val ex = assertThrows<IllegalArgumentException> { mis.valideerTimeouts() }

        assertTrue(ex.message!!.contains("inner-timeout-seconds"), "Was: ${ex.message}")
    }

    @Test
    fun `valideerTimeouts werpt IllegalArgumentException als magazijn-query-timeout 0 is`() {
        val mis = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 0L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = testBulkhead,
            circuitBreaker = testBreaker,
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        )

        val ex = assertThrows<IllegalArgumentException> { mis.valideerTimeouts() }

        assertTrue(ex.message!!.contains("magazijn-query-timeout-seconds"), "Was: ${ex.message}")
    }

    @Test
    fun `valideerTimeouts werpt IllegalArgumentException als cache-await-timeout 0 is`() {
        val mis = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 0L,
            bulkhead = testBulkhead,
            circuitBreaker = testBreaker,
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        )

        val ex = assertThrows<IllegalArgumentException> { mis.valideerTimeouts() }

        assertTrue(ex.message!!.contains("cache-await-timeout-seconds"), "Was: ${ex.message}")
    }

    @Test
    fun `outer-await-timeout op resolver wrapt naar resolverMislukt en zet FOUT-status`() {
        // Resource-hang vóór subscription: outer-await werpt → resolverMislukt.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns
            Uni.createFrom().emitter<Set<String>> { /* never emit */ }
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<ProfielServiceFoutException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(ProfielServiceFoutException.Categorie.RESOLVER_MISLUKT, ex.categorie)
        // Mutiny's TimeoutException is RuntimeException, niet j.u.c.TimeoutException.
        assertTrue(
            ex.cause is io.smallrye.mutiny.TimeoutException || ex.cause is java.util.concurrent.TimeoutException,
            "Cause moet outer-timeout zijn: ${ex.cause}",
        )
        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `cleanup-fail tijdens Profiel-fout laat oorspronkelijke ProfielServiceFoutException winnen`() {
        // Cleanup-fail mag oorspronkelijke ProfielServiceFoutException niet overschrijven (zou 500 → 503-misclassificatie geven).
        val origineel = ProfielServiceFoutException.upstreamError(503)

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().failure(origineel)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(RuntimeException("Redis ook down"))

        val ex = assertThrows<ProfielServiceFoutException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertSame(origineel, ex, "Oorspronkelijke exception moet winnen, niet cleanup-fout")
    }

    @Test
    fun `lege resolver-set met store-failure emit OPHALEN_FOUT-event met referentie en zet FOUT-status`() {
        // SSE-stream is al gestart bij empty-resolver-set; client krijgt OPHALEN_FOUT-event
        // i.p.v. mid-stream HTTP-500. Referentie verbindt event naar cleanup-log.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(emptySet<String>())
        every { clientFactory.getAllMagazijnen() } returns emptyMap()
        every { berichtenCache.slaRondeOp(cacheKey, emptyList(), any(), any()) } returns
            Uni.createFrom().failure(RuntimeException("Redis store down"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(5))

        assertEquals(1, events.size)
        val fout = assertInstanceOf(OphalenFout::class.java, events[0])

        assertEquals(0, fout.totaalMagazijnen)
        org.junit.jupiter.api.Assertions.assertDoesNotThrow {
            UUID.fromString(fout.referentie)
        }
        assertTrue(
            fout.foutmelding.contains("(ref: ${fout.referentie})"),
            "Foutmelding moet de (ref: <UUID>)-suffix dragen die het referentie-veld spiegelt; was: ${fout.foutmelding}",
        )
        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `een Throwable op het blocking lege-magazijn-pad wordt door de bestaande catch gevangen`() {
        // `await().atMost(...)` verpakt een niet-RuntimeException in een CompletionException, die
        // wél een Exception is. Daarom volstaat `catch (e: Exception)` op de blocking paden, terwijl
        // de reactieve recovers op Throwable moeten filteren. Deze test bewaakt die aanname: valt
        // hij ooit om, dan moeten de blocking catches mee verbreed worden.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(emptySet<String>())
        every { clientFactory.getAllMagazijnen() } returns emptyMap()
        every { berichtenCache.slaRondeOp(cacheKey, emptyList(), any(), any()) } returns
            Uni.createFrom().failure(NoStackTraceThrowable("Redis waiting queue is full"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(5))

        assertInstanceOf(OphalenMisluktVoorBevraging::class.java, events.single())
    }

    @Test
    fun `een Vert-x-fout bij het opslaan na bevraging levert OPHALEN_FOUT met referentie`() {
        // Alle organisaties zijn bevraagd en hebben geantwoord; alleen het bewaren mislukt. De
        // gebruiker moet horen dat het ophalen niet bewaard kon worden en dat hij opnieuw moet
        // ophalen — niet in een afgekapte verbinding blijven hangen.
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { client.getBerichten(any(), any(), any(), any()) } returns eenPagina(testMagazijnBericht())
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns
            Uni.createFrom().failure(NoStackTraceThrowable("Redis waiting queue is full"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(10))

        val fout = assertInstanceOf(OphalenFout::class.java, events.last())

        assertTrue(
            fout.foutmelding.contains("(ref: ${fout.referentie})"),
            "Foutmelding moet de (ref: <UUID>)-suffix dragen; was: ${fout.foutmelding}",
        )
        assertTrue(
            events.filterIsInstance<OphalenGereed>().isEmpty(),
            "een mislukte opslag mag niet als GEREED eindigen",
        )
    }

    @Test
    fun `een Vert-x-fout uit een magazijn-bevraging levert FOUT, niet NIET_OPGEHAALD`() {
        // De per-magazijn recover filterde op Exception; een Throwable viel door naar het
        // vangnet en werd daar als OVERBELAST geclassificeerd. Dat zegt "niet bevraagd" terwijl
        // het magazijn wél bevraagd is en gefaald heeft — een onjuiste uitspraak richting de
        // gebruiker.
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { client.getBerichten(any(), any(), any(), any()) } throws
            NoStackTraceThrowable("Redis waiting queue is full")

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(10))

        val voltooid = events.filterIsInstance<MagazijnBevragingMislukt>().single()

        assertEquals(MagazijnStatus.FOUT, voltooid.status)
    }

    /**
     * Wie niet leverde, moet na de stroom nog terug te vinden zijn: de lijst draagt het verder
     * naar verversen en bladeren. Drie cardinaliteiten, en de namen staan zo dat sorteren op
     * magazijnId of op volgorde van afloop een andere uitkomst geeft dan sorteren op naam.
     */
    @ParameterizedTest(name = "{0} van 3 mislukt")
    @ValueSource(ints = [0, 1, 2])
    fun `de bewaarde aggregatiestatus noemt wie niet leverde, gesorteerd op naam`(aantalMislukt: Int) {
        val organisaties = listOf("magazijn-a" to "Zuid", "magazijn-b" to "Belasting", "magazijn-c" to "Noord")
        val mislukt = organisaties.take(aantalMislukt).map { it.first }.toSet()

        val magazijnen = organisaties.associate { (id, naam) ->
            val client = mockk<MagazijnClient>()

            if (id in mislukt) {
                every { client.getBerichten(any(), any(), any(), any()) } throws
                    NoStackTraceThrowable("magazijn stuk")
            } else {
                every { client.getBerichten(any(), any(), any(), any()) } returns
                    MagazijnBerichtenResponse(emptyList(), totalElements = 0L, totalPages = 0)
            }

            id to IngeschrevenMagazijn(client, naam)
        }

        val bewaard = slot<AggregationStatus>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(magazijnen.keys)
        every { clientFactory.getAllMagazijnen() } returns magazijnen
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), capture(bewaard), any()) } returns Uni.createFrom().item(true)

        service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        val verwacht = organisaties.filter { it.first in mislukt }
            .map { (id, naam) -> NietGeleverd(id, naam, MagazijnFoutStatus.FOUT) }
            .sortedBy { it.naam }

        assertEquals(verwacht, bewaard.captured.nietGeleverd)
        assertEquals(aantalMislukt, bewaard.captured.mislukt)
    }

    /**
     * Wie niet alles leverde, moet na de stream nog terug te vinden zijn, net als wie niets leverde.
     * Dezelfde opzet: drie cardinaliteiten, en namen die een andere volgorde geven dan magazijnId.
     */
    @ParameterizedTest(name = "{0} van 3 afgekapt")
    @ValueSource(ints = [0, 1, 2])
    fun `de bewaarde aggregatiestatus noemt wie niet alles leverde, gesorteerd op naam`(aantalAfgekapt: Int) {
        val organisaties = listOf("magazijn-a" to "Zuid", "magazijn-b" to "Belasting", "magazijn-c" to "Noord")
        val afgekapt = organisaties.take(aantalAfgekapt).map { it.first }.toSet()

        val magazijnen = organisaties.associate { (id, naam) ->
            val client = mockk<MagazijnClient>()

            every { client.getBerichten(any(), any(), any(), any()) } returns if (id in afgekapt) {
                MagazijnBerichtenResponse(magazijnBerichten(1), totalElements = 812L, totalPages = 1)
            } else {
                MagazijnBerichtenResponse(magazijnBerichten(1), totalElements = 1L, totalPages = 1)
            }

            id to IngeschrevenMagazijn(client, naam)
        }

        val bewaard = slot<AggregationStatus>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(magazijnen.keys)
        every { clientFactory.getAllMagazijnen() } returns magazijnen
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), capture(bewaard), any()) } returns Uni.createFrom().item(true)

        service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        val verwacht = organisaties.filter { it.first in afgekapt }
            .map { (id, naam) -> Afgekapt(id, naam, 1, 812L) }
            .sortedBy { it.naam }

        assertEquals(verwacht, bewaard.captured.afgekapt)
        assertEquals(3, bewaard.captured.geslaagd)
    }

    @Test
    fun `lock-acquire-fout (Redis I-O onbereikbaar) levert 503 en doet best-effort cleanup`() {
        // Cause-walking detecteert IOException ook als Mutiny 'm wrapt.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(java.io.IOException("Redis connection lost"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(503, ex.response.status)
        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `lock-acquire-fout (onverwachte RuntimeException, geen IO of timeout) levert 500`() {
        // Eigen-code-bug → 500, geen 503: client retry'd niet op niet-transient fout.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(NullPointerException("interne bug"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(500, ex.response.status)
        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `lock-acquire JSON-serialisatie-fout (cause-gewrapt) levert 500 niet 503`() {
        // Cause-walking moet JPE-cause door Mutiny-wrap heen alsnog naar 500 routeren.
        val jpe = com.fasterxml.jackson.core.JsonParseException(null, "Onleesbare status")
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(RuntimeException("wrapper", jpe))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(500, ex.response.status)
    }

    @Test
    fun `magazijn JsonProcessingException levert schema-drift foutmelding in MagazijnEvent`() {
        // Schema-drift moet eigen-foutmelding krijgen, niet als generieke netwerkfout maskeren.
        val client = mockk<MagazijnClient>()
        val parseFout = JsonParseException(null, "Unexpected token at position 42")

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Test magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } throws ProcessingException(parseFout)
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooidEvent = events.filterIsInstance<MagazijnBevragingMislukt>().single()

        assertEquals(MagazijnStatus.FOUT, voltooidEvent.status)
        assertTrue(
            voltooidEvent.foutmelding.contains("schema-drift"),
            "Foutmelding moet schema-drift signaleren, niet generieke netwerk-fout: ${voltooidEvent.foutmelding}",
        )
    }

    @Test
    fun `createBericht retourneert het bericht zelf`() {
        val bericht = testBericht()
        every { berichtenCache.createBericht(bericht, ontvanger) } returns Uni.createFrom().voidItem()

        val result = service.createBericht(bericht, ontvanger).await().indefinitely()

        assertNotNull(result)
        assertEquals(bericht.berichtId, result.berichtId)
    }

    @Test
    fun `getBerichtById delegeert naar cache`() {
        val bericht = testBericht()
        every { berichtenCache.getById(bericht.sleutel, ontvanger) } returns Uni.createFrom().item(bericht)

        val result = service.getBerichtById(bericht.sleutel, ontvanger).await().indefinitely()

        assertNotNull(result)
        assertEquals(bericht.berichtId, result!!.berichtId)
    }

    @Test
    fun `updateBerichtMetadata delegeert status-update naar cache`() {
        val bericht = testBericht()
        val updated = bericht.copy(status = Leesstatus.GELEZEN)
        every { berichtenCache.updateBerichtMetadata(bericht.sleutel, ontvanger, "GELEZEN", null) } returns Uni.createFrom().item(updated)

        val result = service.updateBerichtMetadata(bericht.sleutel, ontvanger, "GELEZEN", null).await().indefinitely()

        assertNotNull(result)
        assertEquals(Leesstatus.GELEZEN, result!!.status)
    }

    @Test
    fun `updateBerichtMetadata delegeert map-update naar cache`() {
        val bericht = testBericht()
        val updated = bericht.copy(map = "archief")
        every { berichtenCache.updateBerichtMetadata(bericht.sleutel, ontvanger, null, "archief") } returns Uni.createFrom().item(updated)

        val result = service.updateBerichtMetadata(bericht.sleutel, ontvanger, null, "archief").await().indefinitely()

        assertNotNull(result)
        assertEquals("archief", result!!.map)
    }

    @Test
    fun `updateBerichtMetadata delegeert gecombineerde update naar cache`() {
        val bericht = testBericht()
        val updated = bericht.copy(status = Leesstatus.GELEZEN, map = "archief")
        every { berichtenCache.updateBerichtMetadata(bericht.sleutel, ontvanger, "gelezen", "archief") } returns Uni.createFrom().item(updated)

        val result = service.updateBerichtMetadata(bericht.sleutel, ontvanger, "gelezen", "archief").await().indefinitely()

        assertNotNull(result)
        assertEquals(Leesstatus.GELEZEN, result!!.status)
        assertEquals("archief", result.map)
    }

    @Test
    fun `updateAggregationStatus(BEZIG, totaalMagazijnen) fail levert 503 en FOUT-cleanup`() {
        // Tweede status-write na geslaagde lock; cleanup moet lock vrijgeven, anders 60s hang.
        val client = mockk<MagazijnClient>(relaxed = true)

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(RuntimeException("Redis update faalde"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(503, ex.response.status)
        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `cache double-fail (store + status fail) produceert OPHALEN_FOUT event`() {
        // Pipeline moet event emitten (niet hangen, niet 500-throwen naar SSE).
        // Lock leunt dan op Redis-TTL — geaccepteerd, beter dan oneindig vasthouden.
        val client = mockk<MagazijnClient>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns
            Uni.createFrom().failure(RuntimeException("Redis store down"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(RuntimeException("Redis status ook down"))

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val fouten = events.filterIsInstance<OphalenFout>()

        assertEquals(1, fouten.size, "Verwacht 1 OPHALEN_FOUT-event in: $events")
        org.junit.jupiter.api.Assertions.assertDoesNotThrow {
            UUID.fromString(fouten[0].referentie)
        }
        // De referentie staat zowel in de foutmelding-tekst ("(ref: ...)") als in het
        // gestructureerde referentie-veld; de tekst meldt expliciet dat eerder getoonde
        // per-magazijn-resultaten niet bewaard zijn.
        assertTrue(
            fouten[0].foutmelding.startsWith("Resultaten konden niet worden opgeslagen"),
            "Foutmelding moet melden dat resultaten niet bewaard zijn; was: ${fouten[0].foutmelding}",
        )
        assertTrue(
            fouten[0].foutmelding.contains("(ref: ${fouten[0].referentie})"),
            "Foutmelding moet (ref: <UUID>)-suffix dragen; was: ${fouten[0].foutmelding}",
        )
    }

    @ParameterizedTest(name = "markeren faalt={0}")
    @ValueSource(booleans = [false, true])
    fun `na een dubbele cachefout markeert de ronde de ontvanger alsnog voor de veegtaak`(markerenFaalt: Boolean) {
        // Kruiste de ronde met een uitlog, dan blijft er anders iets staan dat de veegtaak niet kent.
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().failure(RuntimeException("store voor ${ontvanger.waarde}"))
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().failure(RuntimeException("status voor ${ontvanger.waarde}"))

        if (markerenFaalt) every { sessies.markeerVoorVeeg(ontvanger) } returns Uni.createFrom().failure(RuntimeException("Redis weg"))

        val regels = vangLog {
            val events = service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

            assertEquals(1, events.filterIsInstance<OphalenMisluktNaBevraging>().size, "Events: $events")
        }

        verify(exactly = 1) { sessies.markeerVoorVeeg(ontvanger) }
        assertEquals(if (markerenFaalt) 1 else 0, regels.count { it.contains(ALERT_OPRUIMEN) }, "Log: $regels")
        listOf("Fout bij opslaan in cache", "[ALERT cache_doublefail]").forEach { soort ->
            assertTrue(regels.any { soort in it && RuntimeException::class.java.name in it }, "$soort, met het type van de fout: $regels")
        }
        assertTrue(regels.none { it.contains(ontvanger.waarde) }, "de BSN hoort niet in de log: $regels")
    }

    @Test
    fun `wachtbudget korter dan de query-timeout faalt fail-fast`() {
        // De wachtrij is voor een bevraging alsnog een zeef als haar budget verstrijkt vóórdat er
        // ook maar één permit kán vrijkomen — een permit komt pas terug als de call die hem houdt
        // klaar is, en die mag tot de query-timeout duren.
        val teKrap = MagazijnAggregatieBulkhead(maxConcurrent = 20, maxParallelPerRonde = 20, maxWachttijdMs = 9999L)

        val fout = assertThrows<IllegalArgumentException> {
            BerichtensessiecacheService(
                berichtenCache, clientFactory, validator, resolver,
                innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
                paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
                magazijnQueryTimeoutSeconds = 10L,
                magazijnReadTimeoutMs = 12000L,
                cacheAwaitTimeoutSeconds = 5L,
                bulkhead = teKrap,
                circuitBreaker = testBreaker,
                sessies = sessies,
                aggregationLockTtl = LOCK_TTL,
            ).valideerTimeouts()
        }

        assertTrue(
            fout.message!!.contains("max-wachttijd-ms"),
            "De melding moet de knop noemen die te laag staat; was: ${fout.message}",
        )
    }

    @Test
    fun `boundary - wachtbudget exact gelijk aan de query-timeout is toegestaan`() {
        // Pinned off-by-one: de check is `>=`, niet `>`.
        val exact = MagazijnAggregatieBulkhead(maxConcurrent = 20, maxParallelPerRonde = 20, maxWachttijdMs = 10_000L)

        BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = exact,
            circuitBreaker = testBreaker,
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        ).valideerTimeouts()
    }

    @Test
    fun `magazijn met meer berichten dan de cap levert de nieuwste plus een afkap-signaal`() {
        // De cap begrenst, hij faalt niet: de post én de mededeling dat er meer is.
        val serviceMetLageCap = serviceMet(MagazijnPaginaLezer(paginaGrootte = 2, maxBerichtenPerMagazijn = 2))
        val client = mockk<MagazijnClient>()

        val bewaard = slot<AggregationStatus>()

        stubAggregatie(client)
        every { berichtenCache.slaRondeOp(cacheKey, any(), capture(bewaard), any()) } returns Uni.createFrom().item(true)
        every { client.getBerichten(any(), any(), any(), any()) } returns
            MagazijnBerichtenResponse(magazijnBerichten(2), totalElements = 5L, totalPages = 3)

        val events = serviceMetLageCap.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingGeslaagd>().single()

        assertEquals(MagazijnStatus.OK, voltooid.status, "afkappen is geen storing")
        assertEquals(2, voltooid.aantalBerichten)
        assertTrue(voltooid.afgekapt, "afkap-signaal moet op het event staan")
        assertEquals(5L, voltooid.totaalBeschikbaar)
        assertEquals(listOf(Afgekapt("magazijn-a", "Magazijn A", 2, 5L)), bewaard.captured.afgekapt, "en ook in de sessie")
    }

    @Test
    fun `magazijn met meer pagina's levert alle berichten, niet alleen de eerste pagina`() {
        // Zonder doorpagineren bleef het bij de eerste pagina.
        val serviceMetKleinePaginas =
            serviceMet(MagazijnPaginaLezer(paginaGrootte = 2, maxBerichtenPerMagazijn = 100))
        val client = mockk<MagazijnClient>()
        val alle = magazijnBerichten(5)

        stubAggregatie(client)
        every { client.getBerichten(any(), any(), 0, any()) } returns
            MagazijnBerichtenResponse(alle.subList(0, 2), totalElements = 5L, totalPages = 3)
        every { client.getBerichten(any(), any(), 1, any()) } returns
            MagazijnBerichtenResponse(alle.subList(2, 4), totalElements = 5L, totalPages = 3)
        every { client.getBerichten(any(), any(), 2, any()) } returns
            MagazijnBerichtenResponse(alle.subList(4, 5), totalElements = 5L, totalPages = 3)

        val events = serviceMetKleinePaginas.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingGeslaagd>().single()

        assertEquals(5, voltooid.aantalBerichten, "alle pagina's moeten meetellen")
        assertEquals(false, voltooid.afgekapt, "binnen de cap wordt er niets afgekapt")
        assertEquals(5L, voltooid.totaalBeschikbaar, "het totaal gaat ook zonder afkap mee")
        verify(exactly = 1) { client.getBerichten(any(), any(), 2, any()) }
    }

    @Test
    fun `magazijn dat een grotere pagina levert dan gevraagd wordt geweigerd`() {
        // Een respons waarop niet te pagineren valt en die onbegrensd is: dat is wél een fout.
        val serviceMetKleinePaginas =
            serviceMet(MagazijnPaginaLezer(paginaGrootte = 2, maxBerichtenPerMagazijn = 100))
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { client.getBerichten(any(), any(), any(), any()) } returns
            MagazijnBerichtenResponse(magazijnBerichten(3))

        val events = serviceMetKleinePaginas.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingMislukt>().single()

        assertEquals(MagazijnStatus.FOUT, voltooid.status)
        assertTrue(
            voltooid.foutmelding.contains("paginering genegeerd"),
            "Foutmelding moet de contractbreuk noemen: ${voltooid.foutmelding}",
        )
    }

    @Test
    fun `raw RuntimeException uit MagazijnClient levert generieke foutmelding (geen recon-leak)`() {
        // BIO 14.1.3: generiek bericht aan eindgebruiker; bug-vs-upstream alleen in log.
        val client = mockk<MagazijnClient>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } throws NullPointerException("gegenereerde client NPE")
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingMislukt>().single()

        assertEquals(MagazijnStatus.FOUT, voltooid.status)
        assertEquals("Magazijn kon niet geraadpleegd worden", voltooid.foutmelding)
    }

    @Test
    fun `vol bulkhead levert NIET_OPGEHAALD na het wachtbudget en bezet geen extra permit`() {
        // maxConcurrent=1, permit vooraf vastgehouden → de bevraging wacht zijn budget vol en levert
        // dan de eigen status NIET_OPGEHAALD (geen storing van dat magazijn), zonder zelf een permit
        // te claimen. Budget en query-timeout allebei op één seconde: dat is de ondergrens die de
        // kruisvalidatie toelaat, en houdt de test kort.
        val volBulkhead = MagazijnAggregatieBulkhead(maxConcurrent = 1, maxParallelPerRonde = 1, maxWachttijdMs = 1000L)
        val vastgehouden = volBulkhead.begrensd(
            label = "test",
            verlopen = { Uni.createFrom().item("x") },
            taak = { Uni.createFrom().nothing<String>() },
        ).subscribe().with({}, {})

        val serviceVolBulkhead = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 1L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = volBulkhead,
            circuitBreaker = MagazijnCircuitBreaker(drempel = 3, openSeconds = 30L),
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        ).also { it.valideerTimeouts() }

        val client = mockk<MagazijnClient>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)

        val bewaard = slot<AggregationStatus>()

        every { berichtenCache.slaRondeOp(cacheKey, any(), capture(bewaard), any()) } returns Uni.createFrom().item(true)

        val start = System.nanoTime()
        val events = serviceVolBulkhead.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))
        val verstrekenMs = (System.nanoTime() - start) / 1_000_000

        val voltooid = events.filterIsInstance<MagazijnBevragingMislukt>().single()

        // Zonder deze assertie blijft de test ook groen als de bevraging weer meteen afgewezen
        // wordt: de status en de melding zijn dan immers dezelfde. Het wachten zélf is wat deze
        // wijziging toevoegt, dus dat hoort gepind te zijn.
        assertTrue(
            verstrekenMs >= 1000L,
            "de bevraging hoort haar wachtbudget van 1000 ms vol te maken; verstreken: $verstrekenMs ms",
        )
        assertEquals(MagazijnStatus.NIET_OPGEHAALD, voltooid.status)
        assertTrue(
            voltooid.foutmelding.contains("Nog niet opgehaald"),
            "Foutmelding moet 'nog niet opgehaald' signaleren i.p.v. een storing: ${voltooid.foutmelding}",
        )
        // De magazijn-call is nooit gestart: de afwijzing claimt geen permit (blijft 0 = vastgehouden).
        assertEquals(0, volBulkhead.vrijePermits())
        // Niet opgehaald is ook niet geleverd: na verversen moet de lijst dat nog weten.
        assertEquals(
            listOf(NietGeleverd("magazijn-a", "Magazijn A", MagazijnFoutStatus.NIET_OPGEHAALD)),
            bewaard.captured.nietGeleverd,
        )

        // En zo komt het bij het portaal aan: op de eigen teller, niet op die van de storingen. Wie
        // deze twee samenvoegt, laat een samenvattende regel "1 mislukt" melden terwijl er niets
        // stuk is en opnieuw ophalen juist helpt.
        val slot = events.filterIsInstance<OphalenGereed>().single()

        assertEquals(1, slot.nietOpgehaald)
        assertEquals(0, slot.mislukt)
        assertEquals(0, slot.geslaagd)
        assertEquals(1, slot.totaalMagazijnen)

        // verify getBerichten nooit aangeroepen: bevestigt dat de call daadwerkelijk werd overgeslagen.
        verify(exactly = 0) { client.getBerichten(any(), any(), any(), any()) }

        vastgehouden.cancel()
    }

    @Test
    fun `bulkhead-permit wordt vrijgegeven na een geslaagde aggregatie`() {
        // Permit-balans door de échte stream-pipeline (onTermination-release): met maxConcurrent=1
        // moet na één geslaagde ophaling de permit terug zijn, anders zou een volgende call lekken.
        val balansBulkhead = MagazijnAggregatieBulkhead(maxConcurrent = 1, maxParallelPerRonde = 1, maxWachttijdMs = 15000L)
        val serviceBalans = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = balansBulkhead,
            circuitBreaker = MagazijnCircuitBreaker(drempel = 3, openSeconds = 30L),
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        ).also { it.valideerTimeouts() }

        val client = mockk<MagazijnClient>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(listOf(testMagazijnBericht()))
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = serviceBalans.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingGeslaagd>().single()

        assertEquals(1, balansBulkhead.vrijePermits(), "permit teruggegeven na geslaagde aggregatie")
    }

    /**
     * Het portaal bouwt tijdens de ronde zijn mappenoverzicht uit deze tellingen. De gevallen lokken
     * elk een eigen fout uit: niets geleverd, alleen Postvak IN (null mag geen map "null" worden),
     * één map, en een mix waarin duplicaten opgeteld, hoofdletters onderscheiden en de volgorde van
     * levering losgelaten moet worden.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("mappenPerLevering")
    fun `een geslaagde bevraging telt de mappen in de geleverde berichten`(
        geval: String,
        mapPerBericht: List<String?>,
        verwacht: List<MapTelling>,
    ) {
        val client = mockk<MagazijnClient>()

        val berichten = mapPerBericht.mapIndexed { index, map ->
            testMagazijnBericht().copy(
                berichtId = UUID.fromString("00000000-0000-0000-0000-%012d".format(index + 1)),
                status = MagazijnBericht.MagazijnBerichtStatus(map = map),
            )
        }

        stubAggregatie(client)
        every { client.getBerichten(any(), any(), any(), any()) } returns
            MagazijnBerichtenResponse(berichten, totalElements = berichten.size.toLong(), totalPages = 1)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))
        val voltooid = events.filterIsInstance<MagazijnBevragingGeslaagd>().single()

        assertEquals(mapPerBericht.size, voltooid.aantalBerichten)
        assertEquals(verwacht, voltooid.mappen, geval)
    }

    @ParameterizedTest(name = "{0} organisaties tegen een grens van 5")
    @ValueSource(ints = [5, 6, 50])
    fun `elke organisatie wordt bevraagd, ook boven de gelijktijdigheidsgrens`(aantalMagazijnen: Int) {
        // Het acceptatiecriterium: de grens vertaalt zich in wachten, niet in weglaten.
        // Drie cardinaliteiten: precies op de grens (geen wachtrij), één erboven (één wachtende) en
        // ruim erboven (tien golven). Elke bevraging houdt zijn permit even vast, zodat de
        // wachtenden echt op een vrijkomende permit moeten wachten.
        val grens = 5
        val bulkheadMetGrens = MagazijnAggregatieBulkhead(
            maxConcurrent = grens,
            maxParallelPerRonde = grens,
            maxWachttijdMs = 30_000L,
        )
        val serviceMetGrens = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 10L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = bulkheadMetGrens,
            circuitBreaker = MagazijnCircuitBreaker(drempel = 3, openSeconds = 30L),
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        ).also { it.valideerTimeouts() }

        val magazijnIds = (1..aantalMagazijnen).map { nummer -> "magazijn-%03d".format(nummer) }
        val magazijnen = magazijnIds.associateWith {
            val client = mockk<MagazijnClient>()
            val bericht = testMagazijnBericht().copy(berichtId = UUID.randomUUID())

            every { client.getBerichten(any(), any(), any(), any()) } answers {
                // Even vasthouden zodat de permits daadwerkelijk schaars zijn tijdens de ronde.
                Thread.sleep(5)
                // Mét de tellers, zodat de pagineerlus na deze ene pagina klaar is: dit gaat over
                // de wachtrij, niet over doorpagineren.
                eenPagina(bericht)
            }

            IngeschrevenMagazijn(client, "Organisatie")
        }

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(magazijnIds.toSet())
        every { clientFactory.getAllMagazijnen() } returns magazijnen
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = serviceMetGrens.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(60))

        val gestart = events.filterIsInstance<MagazijnBevragingGestart>()
        val geslaagd = events.filterIsInstance<MagazijnBevragingGeslaagd>()

        assertEquals(magazijnIds.toSet(), gestart.map { it.magazijnId }.toSet(), "elke organisatie krijgt een GESTART-event")
        assertEquals(magazijnIds.toSet(), geslaagd.map { it.magazijnId }.toSet(), "elke organisatie is daadwerkelijk bevraagd")
        assertTrue(
            events.filterIsInstance<MagazijnBevragingMislukt>().isEmpty(),
            "geen enkele organisatie mag wegvallen: ${events.filterIsInstance<MagazijnBevragingMislukt>()}",
        )

        // De volledige lijst gaat vooruit: een wachtende organisatie is zichtbaar als "wordt nog
        // opgehaald" en niet afwezig.
        assertEquals(
            aantalMagazijnen,
            events.takeWhile { it is MagazijnBevragingGestart }.size,
            "alle GESTART-events horen vóór de eerste uitkomst te komen",
        )

        val gereed = events.filterIsInstance<OphalenGereed>().single()

        assertEquals(aantalMagazijnen, gereed.geslaagd)
        assertEquals(0, gereed.mislukt)
        assertEquals(0, gereed.nietOpgehaald)
        assertEquals(aantalMagazijnen, gereed.totaalMagazijnen)
        assertEquals(grens, bulkheadMetGrens.vrijePermits(), "alle permits terug na de ronde")
    }

    @Test
    fun `een wachtende organisatie verbruikt geen wachtbudget - ze wordt pas op haar beurt bevraagd`() {
        // Onderscheidt de twee lagen: de ronde biedt niet alle bevragingen tegelijk aan, maar pakt de
        // volgende zodra er één afgerond is. Zou de merge wél in één keer op alle 50 substreams
        // subscriben, dan stonden er 45 tegelijk op een permit te wachten en zou het krappe
        // wachtbudget verstrijken vóórdat ze aan de beurt waren — met NIET_OPGEHAALD als gevolg.
        // Met de per-ronde-grens is er bij elke subscription juist een permit vrijgekomen.
        val grens = 5
        val bulkheadKortBudget = MagazijnAggregatieBulkhead(
            maxConcurrent = grens,
            maxParallelPerRonde = grens,
            maxWachttijdMs = 2000L,
        )
        val serviceKortBudget = BerichtensessiecacheService(
            berichtenCache, clientFactory, validator, resolver,
            innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
            paginaLezer = MagazijnPaginaLezer(paginaGrootte = 100, maxBerichtenPerMagazijn = 1000),
            magazijnQueryTimeoutSeconds = 2L,
            magazijnReadTimeoutMs = 12000L,
            cacheAwaitTimeoutSeconds = 5L,
            bulkhead = bulkheadKortBudget,
            circuitBreaker = MagazijnCircuitBreaker(drempel = 3, openSeconds = 30L),
            sessies = sessies,
            aggregationLockTtl = LOCK_TTL,
        ).also { it.valideerTimeouts() }

        // 100 organisaties × 200 ms bij 5 tegelijk = twintig golven van 200 ms; de hele ronde duurt
        // dus ruim langer (~4 s) dan het wachtbudget van 2 s. De marge tot de query-timeout van
        // 2 s is een factor tien op de calls van 200 ms, zodat een trage runner de test niet op
        // een TIMEOUT laat omvallen.
        val magazijnIds = (1..100).map { nummer -> "magazijn-%03d".format(nummer) }
        val magazijnen = magazijnIds.associateWith {
            val client = mockk<MagazijnClient>()
            val bericht = testMagazijnBericht().copy(berichtId = UUID.randomUUID())

            every { client.getBerichten(any(), any(), any(), any()) } answers {
                Thread.sleep(200)
                eenPagina(bericht)
            }

            IngeschrevenMagazijn(client, "Organisatie")
        }

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(magazijnIds.toSet())
        every { clientFactory.getAllMagazijnen() } returns magazijnen
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = serviceKortBudget.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(60))

        val nietOpgehaald = events.filterIsInstance<MagazijnBevragingMislukt>()
            .filter { it.status == MagazijnStatus.NIET_OPGEHAALD }

        assertTrue(
            nietOpgehaald.isEmpty(),
            "geen organisatie hoort haar wachtbudget te verbranden terwijl ze nog in de wachtrij staat: $nietOpgehaald",
        )
        assertEquals(magazijnIds.size, events.filterIsInstance<MagazijnBevragingGeslaagd>().size)
    }

    @Test
    fun `boundary - magazijn precies op de cap wordt niet als afgekapt gemeld`() {
        // Grensgeval: precies de cap. Zonder het totaal van het magazijn zou dat "er is meer" geven.
        val serviceMetLageCap = serviceMet(MagazijnPaginaLezer(paginaGrootte = 2, maxBerichtenPerMagazijn = 2))
        val client = mockk<MagazijnClient>()

        stubAggregatie(client)
        every { client.getBerichten(any(), any(), any(), any()) } returns
            MagazijnBerichtenResponse(magazijnBerichten(2), totalElements = 2L, totalPages = 1)

        val events = serviceMetLageCap.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingGeslaagd>().single()

        assertEquals(2, voltooid.aantalBerichten)
        assertEquals(false, voltooid.afgekapt, "alles opgehaald, dus niets af te kappen")
        assertEquals(2L, voltooid.totaalBeschikbaar, "zonder afkap gelijk aan aantalBerichten")
    }

    @Test
    fun `bericht met ongeldige ontvanger wordt gedropt zonder de magazijn-aggregatie te laten falen`() {
        // Partial-failure: toBericht bouwt nu het gevalideerde ontvanger-domeintype en kan gooien
        // (ongeldige elfproef). Eén pathologisch bericht mag de hele magazijn-bevraging niet kapot
        // maken — het wordt gedropt en de rest komt door (status OK).
        val client = mockk<MagazijnClient>()
        val geldig = testMagazijnBericht().copy(berichtId = UUID.fromString("00000000-0000-0000-0000-000000000001"))
        val ongeldig = testMagazijnBericht().copy(
            berichtId = UUID.fromString("00000000-0000-0000-0000-000000000002"),
            ontvanger = MagazijnBericht.MagazijnOntvanger("BSN", "123456789"),
        )

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(listOf(geldig, ongeldig))
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingGeslaagd>().single()

        assertEquals(1, voltooid.aantalBerichten)
        assertTrue(
            voltooid.afgekapt,
            "een gedropt bericht is ook post die de ontvanger niet krijgt; dat mag niet als 'alles opgehaald' langskomen",
        )
        verify { berichtenCache.slaRondeOp(cacheKey, any(), match { it.afgekapt == listOf(Afgekapt("magazijn-a", "Magazijn A", 1)) }, any()) }
    }

    /**
     * Het magazijn noemt een totaal dat precies klopt met wat het leverde, maar één bericht valt af.
     * Dan is er wél afgekapt, en ligt het totaal boven wat er overblijft: "1 van 2".
     */
    @Test
    fun `een gedropt bericht naast een gemeld totaal bewaart het totaal bij de afgekapte organisatie`() {
        val client = mockk<MagazijnClient>()
        val geldig = testMagazijnBericht().copy(berichtId = UUID.fromString("00000000-0000-0000-0000-000000000001"))
        val ongeldig = testMagazijnBericht().copy(
            berichtId = UUID.fromString("00000000-0000-0000-0000-000000000002"),
            ontvanger = MagazijnBericht.MagazijnOntvanger("BSN", "123456789"),
        )
        val bewaard = slot<AggregationStatus>()

        stubAggregatie(client)
        every { berichtenCache.slaRondeOp(cacheKey, any(), capture(bewaard), any()) } returns Uni.createFrom().item(true)
        every { client.getBerichten(any(), any(), any(), any()) } returns
            MagazijnBerichtenResponse(listOf(geldig, ongeldig), totalElements = 2L, totalPages = 1)

        service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        assertEquals(listOf(Afgekapt("magazijn-a", "Magazijn A", 1, 2L)), bewaard.captured.afgekapt)
    }

    /** Valt het enige bericht af, dan leverde de organisatie niets bruikbaars maar wel een totaal: "0 van 1". */
    @Test
    fun `een organisatie wier enige bericht afvalt staat met nul opgehaald bij afgekapt, niet bij niet geleverd`() {
        val client = mockk<MagazijnClient>()
        val ongeldig = testMagazijnBericht().copy(ontvanger = MagazijnBericht.MagazijnOntvanger("BSN", "123456789"))
        val bewaard = slot<AggregationStatus>()

        stubAggregatie(client)
        every { berichtenCache.slaRondeOp(cacheKey, any(), capture(bewaard), any()) } returns Uni.createFrom().item(true)
        every { client.getBerichten(any(), any(), any(), any()) } returns
            MagazijnBerichtenResponse(listOf(ongeldig), totalElements = 1L, totalPages = 1)

        service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        assertEquals(listOf(Afgekapt("magazijn-a", "Magazijn A", 0, 1L)), bewaard.captured.afgekapt)
        assertEquals(1, bewaard.captured.geslaagd)
        assertEquals(emptyList<NietGeleverd>(), bewaard.captured.nietGeleverd)
    }

    /**
     * Twee organisaties met dezelfde naam: dan beslist het magazijnId. De bevragingen lopen parallel,
     * dus zonder die tweede sleutel hangt de volgorde af van wie het eerst klaar is.
     */
    @Test
    fun `afgekapte organisaties met dezelfde naam staan op magazijnId`() {
        val organisaties = listOf("magazijn-c" to "Belasting", "magazijn-a" to "Belasting", "magazijn-b" to "Noord")
        val magazijnen = organisaties.associate { (id, naam) ->
            val client = mockk<MagazijnClient>()

            every { client.getBerichten(any(), any(), any(), any()) } returns
                MagazijnBerichtenResponse(magazijnBerichten(1), totalElements = 812L, totalPages = 1)

            id to IngeschrevenMagazijn(client, naam)
        }
        val bewaard = slot<AggregationStatus>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(magazijnen.keys)
        every { clientFactory.getAllMagazijnen() } returns magazijnen
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), capture(bewaard), any()) } returns Uni.createFrom().item(true)

        service.haalBerichtenOp(ontvanger).collect().asList().await().atMost(Duration.ofSeconds(15))

        assertEquals(listOf("magazijn-a", "magazijn-c", "magazijn-b"), bewaard.captured.afgekapt.map { it.magazijnId })
    }

    @Test
    fun `lock-acquire JSON-fout via 2-niveau cause-wrap classificeert nog steeds als 500`() {
        // Productie-pad is CompletionException → SyncFailure → JPE (>=2 niveaus).
        // Pinned dat hasCauseOf de volledige chain afloopt (geen 1-niveau-shortcut).
        val jpe = com.fasterxml.jackson.core.JsonParseException(null, "diep genest")
        val gewrapt = RuntimeException("outer", RuntimeException("middle", jpe))

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(gewrapt)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(500, ex.response.status)
    }

    @Test
    fun `lock-acquire-fout (cause-gewrapt InterruptedException) levert 503 en herstelt interrupt-flag`() {
        // Pod-shutdown tijdens lock-acquire: classifier moet INTERRUPTED detecteren en de
        // interrupt-flag herstellen voor bovenliggende graceful-shutdown.
        val gewrapt = RuntimeException("wrap", InterruptedException("pod-shutdown"))
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(gewrapt)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(503, ex.response.status)
        assertTrue(Thread.interrupted(), "Interrupt-flag moet zijn hersteld na catch")
    }

    @Test
    fun `lock-acquire-fout (TimeoutException-cause) levert 503 met timeout-melding`() {
        val gewrapt = RuntimeException("wrap", java.util.concurrent.TimeoutException("await overschreden"))
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns
            Uni.createFrom().failure(gewrapt)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val ex = assertThrows<WebApplicationException> {
            service.haalBerichtenOp(ontvanger)
        }

        assertEquals(503, ex.response.status)
        assertTrue(
            ex.message!!.contains("timeout", ignoreCase = true),
            "Foutmelding moet timeout-specifiek zijn: ${ex.message}",
        )
    }

    @Test
    fun `ConnectException uit MagazijnClient classificeert als NETWORK met generieke foutmelding`() {
        val client = mockk<MagazijnClient>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } throws java.net.ConnectException("connection refused")
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingMislukt>().single()

        assertEquals(MagazijnStatus.FOUT, voltooid.status)
        assertEquals("Magazijn kon niet geraadpleegd worden", voltooid.foutmelding)
    }

    @Test
    fun `magazijn-response met 0 berichten is succesvol (boundary)`() {
        val client = mockk<MagazijnClient>()

        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { client.getBerichten(any(), any(), any(), any()) } returns MagazijnBerichtenResponse(emptyList())
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(15))

        val voltooid = events.filterIsInstance<MagazijnBevragingGeslaagd>().single()

        assertEquals(0, voltooid.aantalBerichten)
    }

    @Test
    fun `CONFIG_DRIFT exception uit resolver emit OPHALEN_FOUT-event ipv 503 en geeft lock vrij`() {
        // Resolver gooit configDrift wanneer alle opt-in OINs onbekend zijn. Service
        // mag NIET 503 throwen (Profiel werkt prima); moet zichtbaar OPHALEN_FOUT-
        // event emitten + lock vrijgeven via sluitRondeAf(FOUT), anders
        // blijft een volgende request 60s vastlopen op de lock.
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns
            Uni.createFrom().failure(ProfielServiceFoutException.configDrift())
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)

        val events = service.haalBerichtenOp(ontvanger).collect().asList()
            .await().atMost(Duration.ofSeconds(5))

        assertEquals(1, events.size)
        val fout = assertInstanceOf(OphalenFout::class.java, events[0])

        assertTrue(
            fout.foutmelding.contains("configuratie"),
            "Foutmelding moet config-mismatch noemen: ${fout.foutmelding}",
        )
        // referentie-veld voor support-correlatie moet geldige UUID-string zijn,
        // én moet als substring in foutmelding voorkomen (riem-en-bretels invariant).
        org.junit.jupiter.api.Assertions.assertDoesNotThrow {
            UUID.fromString(fout.referentie)
        }
        // Strakker dan contains() — pint de "(ref: <id>)"-suffix-conventie vast die
        // de service-comment expliciet belooft; voorkomt stille refactor naar prefix/midden.
        assertTrue(
            fout.foutmelding.endsWith("(ref: ${fout.referentie})"),
            "foutmelding moet '(ref: <id>)'-suffix hebben: ${fout.foutmelding}",
        )
        verify {
            berichtenCache.sluitRondeAf(
                cacheKey,
                match { it.status == OphalenStatus.FOUT },
                any(),
            )
        }
    }

    @Test
    fun `classifyMagazijnFault termineert op steeds-nieuwe-wrapper cause-getter (depth-cap)`() {
        // IdentityHashMap helpt niet als elke cause-call een NIEUW object van dezelfde
        // overridden-cause-subklasse retourneert. Pathologische chain groeit anders
        // onbegrensd; depth-cap moet afkappen.
        class GrowingThrowable : Throwable("growing") {
            override val cause: Throwable get() = GrowingThrowable()
        }

        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(1)) {
            service.classifyMagazijnFault(GrowingThrowable())
        }
    }

    @Test
    fun `classifyMagazijnFault termineert binnen 1s op circular cause-chain`() {
        // Zonder seen-set zou cause-walk oneindig loopen → SSE-stream vast.
        // Twee cycle-varianten: self-cycle (test-mock) + mutual cycle (proxy-wrap).
        val selfCycle = object : Throwable("self") {
            override val cause: Throwable get() = this
        }

        val e1 = RuntimeException("first")
        val e2 = RuntimeException("second")
        e1.initCause(e2)
        e2.initCause(e1)

        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(1)) {
            service.classifyMagazijnFault(selfCycle)
        }
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(1)) {
            service.classifyMagazijnFault(e1)
        }
    }

    @Test
    fun `classifyMagazijnFault matched root-class (cause==null edge)`() {
        // causeChain() includes ex zelf als chain[0]; chain.hasCauseOf(X) moet dus
        // matchen wanneer root direct van type X is en cause==null. Eerdere refactor
        // verwijderde `ex is X` directe checks; deze test borgt dat causeChain dat dekt.
        assertEquals(MagazijnFault.TIMEOUT, service.classifyMagazijnFault(io.smallrye.mutiny.TimeoutException()))
        assertEquals(MagazijnFault.MALFORMED, service.classifyMagazijnFault(JsonParseException(null, "bare")))
        assertEquals(MagazijnFault.INTERNAL_BUG, service.classifyMagazijnFault(RuntimeException("bare")))
    }

    @Test
    fun `classifyMagazijnFault doorloopt cause-chain exact EEN keer per call`() {
        // Regressie-guard: P3-refactor verving N losse hasCauseOf-walks (elk depth-cap-warnf
        // kandidaat → Loki-storm) door één causeChain()-materialisatie + N instanceof-checks
        // tegen de cached list. Counting-Throwable telt cause-accesses; één walk ≈ MAX_CAUSE_DEPTH,
        // een refactor terug naar per-check-walks zou een veelvoud opleveren.
        val counter = java.util.concurrent.atomic.AtomicInteger()

        class CountingGrowingThrowable : Throwable("counting") {
            override val cause: Throwable get() {
                counter.incrementAndGet()
                return CountingGrowingThrowable()
            }
        }

        service.classifyMagazijnFault(CountingGrowingThrowable())

        // Eén walk hoogstens MAX_CAUSE_DEPTH (32) cause-accesses; ruime bovengrens 50
        // dekt eventuele toekomstige cap-verhoging, maar vlagt ≥2 walks (>=64).
        assertTrue(
            counter.get() < 50,
            "Verwacht 1 causeChain-walk (≈32 cause-accesses), maar telde ${counter.get()} — refactor terug naar per-check-walks?",
        )
    }

    @Test
    fun `classifyLockAcquireError termineert binnen 1s op circular cause-chain`() {
        // classifyLockAcquireError deelt causeChain() met classifyMagazijnFault;
        // symmetrische cycle-test voorkomt regressie bij toekomstige divergentie.
        val selfCycle = object : Throwable("self") {
            override val cause: Throwable get() = this
        }

        val e1 = RuntimeException("first")
        val e2 = RuntimeException("second")
        e1.initCause(e2)
        e2.initCause(e1)

        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(1)) {
            service.classifyLockAcquireError(selfCycle)
        }
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(1)) {
            service.classifyLockAcquireError(e1)
        }
    }

    private fun testBericht() = Bericht(
        berichtId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
        afzender = "00000001234567890000",
        afzenderNaam = "Magazijn A",
        ontvanger = ontvanger,
        onderwerp = "Test bericht",
        publicatietijdstip = Instant.parse("2026-03-10T10:00:00Z"),
        magazijnId = "magazijn-a",
        aantalBijlagen = 0,
    )

    /** Dezelfde service, maar met een andere pagineer-instelling (paginagrootte/cap). */
    private fun serviceMet(paginaLezer: MagazijnPaginaLezer) = BerichtensessiecacheService(
        berichtenCache, clientFactory, validator, resolver,
        innerTimeoutSeconds = 2L, outerAwaitSeconds = 3L,
        magazijnQueryTimeoutSeconds = 10L,
        magazijnReadTimeoutMs = 12000L,
        cacheAwaitTimeoutSeconds = 5L,
        bulkhead = testBulkhead,
        circuitBreaker = testBreaker,
        sessies = sessies,
        aggregationLockTtl = LOCK_TTL,
        paginaLezer = paginaLezer,
    ).also { it.valideerTimeouts() }

    /**
     * Eén bericht als complete lijst: de tellers zeggen de pagineerlus dat er niets meer volgt, zodat
     * hij na deze pagina stopt. Zonder die tellers blijft hij doorvragen tot zijn tijdsbudget op is.
     */
    private fun eenPagina(bericht: MagazijnBericht) =
        MagazijnBerichtenResponse(listOf(bericht), totalElements = 1L, totalPages = 1)

    /** Lock, resolver, client-factory en cache-writes voor één magazijn dat gewoon antwoordt. */
    private fun stubAggregatie(client: MagazijnClient) {
        every { berichtenCache.trySetAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { resolver.resolve(ontvanger) } returns Uni.createFrom().item(setOf("magazijn-a"))
        every { clientFactory.getAllMagazijnen() } returns mapOf("magazijn-a" to IngeschrevenMagazijn(client, "Magazijn A"))
        every { berichtenCache.updateAggregationStatus(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.slaRondeOp(cacheKey, any(), any(), any()) } returns Uni.createFrom().item(true)
        every { berichtenCache.sluitRondeAf(cacheKey, any(), any()) } returns Uni.createFrom().item(true)
    }

    /** [aantal] berichten met elk een eigen berichtId, zodat de cache ze niet als één ziet. */
    private fun magazijnBerichten(aantal: Int) = (1..aantal).map { volgnummer ->
        testMagazijnBericht().copy(
            berichtId = UUID.fromString("00000000-0000-0000-0000-%012d".format(volgnummer)),
        )
    }

    // Magazijn-wire-vorm (MagazijnBericht) voor fetch-fixtures; de service mapt deze via
    // toBericht naar het cache-domein. Getypeerde ontvanger conform de magazijn-spec.
    private fun testMagazijnBericht() = MagazijnBericht(
        berichtId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
        afzender = "00000001234567890000",
        ontvanger = MagazijnBericht.MagazijnOntvanger("BSN", ontvanger.waarde),
        onderwerp = "Test bericht",
        publicatietijdstip = Instant.parse("2026-03-10T10:00:00Z"),
    )

    /**
     * Het acceptatiecriterium dat foutmeldingen geen interne tellingen of grenswaarden bevatten,
     * is anders alleen door een refactor geborgd: zet iemand de aantallen terug in de melding,
     * dan blijft een test die op `contains("te veel berichten")` assert gewoon groen.
     */
    @Test
    fun `geen enkele eindgebruiker-melding draagt een getal`() {
        val meldingen = MagazijnFault.entries.map { service.foutmeldingVoor(it) }

        meldingen.forEach { melding ->
            assertTrue(
                melding.none { teken -> teken.isDigit() },
                "melding bevat een getal en daarmee mogelijk een interne grenswaarde: $melding",
            )
        }
    }
}
