package nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.smallrye.mutiny.Uni
import io.smallrye.mutiny.helpers.test.AssertSubscriber
import nl.rijksoverheid.moz.fbs.berichtensessiecache.BerichtenboxMeting
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.SessieEinde
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.SessieGeldigheid
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.SessieRegister
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.StartUitkomst
import nl.rijksoverheid.moz.fbs.berichtensessiecache.sessie.VeegKandidaat
import nl.rijksoverheid.moz.fbs.kern.identificatie.Bsn
import nl.rijksoverheid.moz.fbs.kern.identificatie.Identificatienummer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import java.time.Instant
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// Met in-memory buren opgebouwd, zodat elke test zijn eigen hartslag en sessiestaat heeft.
class SessieVolgerTest {

    private val cache = MockBerichtenCache()
    private val aanmeldingen = MockAanmeldingen()
    private val sessies = GeheugenSessieRegister()
    private val volger = SessieVolger(cache, aanmeldingen, sessies, HARTSLAG, MAX_DUUR, LEES_TIMEOUT)

    // Alleen voor de tests die de hartslag zelf toetsen. Elders zou een tik tussen twee stappen van
    // een test vallen en de telling van de items verstoren.
    private val snel = SessieVolger(cache, aanmeldingen, sessies, SNELLE_HARTSLAG, MAX_DUUR, LEES_TIMEOUT)

    private val ontvanger = Bsn("999993653")
    private val ander = Bsn("999990019")

    @Test
    fun `begint met VolgenGestart bij een lopende sessie`() {
        startSessie(ontvanger)

        val volgend = volg(ontvanger)

        volgend.wachtTot { it.isNotEmpty() }
        assertEquals(SessieGebeurtenis.VolgenGestart, volgend.items.first())
    }

    @ParameterizedTest(name = "{0} aangemelde berichten")
    @ValueSource(ints = [0, 1, 3])
    fun `stuurt elk aangemeld bericht van de eigen sessie door`(aantal: Int) {
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }

        val berichten = List(aantal) { bericht(ontvanger) }
        berichten.forEach { meldAan(it) }

        volgend.wachtTot { items -> items.count { it is SessieGebeurtenis.BerichtBijgekomen } == aantal }
        val bijgekomen = volgend.items.filterIsInstance<SessieGebeurtenis.BerichtBijgekomen>()
        assertEquals(berichten, bijgekomen.map { it.bericht })
    }

    @Test
    fun `een berichtenbox telt als open tot hij sluit, ook als de sessie eindigt of niet bestaat`() {
        val registry = SimpleMeterRegistry()
        Metrics.addRegistry(registry)

        try {
            BerichtenboxMeting.registreer()
            fun open() = registry.get("fbs.berichtenbox.open").gauge().value()
            val vooraf = open()
            startSessie(ontvanger)
            startSessie(ander)

            val eerste = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }
            val tweede = volg(ander).also { it.wachtTot { items -> items.isNotEmpty() } }
            assertEquals(vooraf + 2, open())

            eerste.cancel()
            assertEquals(vooraf + 1, open())

            aanmeldingen.stop()
            tweede.awaitCompletion()
            assertEquals(vooraf, open())

            volger.volg(Bsn("999991772"), "geen-sessie").subscribe().withSubscriber(AssertSubscriber.create(10)).awaitCompletion()
            assertEquals(vooraf, open())
        } finally {
            Metrics.removeRegistry(registry)
        }
    }

    @Test
    fun `een bericht voor een andere ontvanger komt niet door`() {
        startSessie(ontvanger)
        startSessie(ander)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }

        meldAan(bericht(ander))

        assertEquals(listOf(SessieGebeurtenis.VolgenGestart), volgend.zonderHartslag())
    }

    @Test
    fun `twee open berichtenboxen van dezelfde ontvanger krijgen allebei het bericht`() {
        startSessie(ontvanger)
        val eerste = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }
        val tweede = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }

        val nieuw = bericht(ontvanger)
        meldAan(nieuw)

        listOf(eerste, tweede).forEach { volgend ->
            // Het doorsturen loopt asynchroon; zonder wachten valt de controle soms vóór de aflevering.
            volgend.wachtTot { items -> items.any { it is SessieGebeurtenis.BerichtBijgekomen } }
            assertEquals(SessieGebeurtenis.BerichtBijgekomen(nieuw), volgend.zonderHartslag().last())
        }
    }

    @Test
    fun `twee magazijnen met hetzelfde berichtnummer komen allebei door`() {
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }

        val vanA = bericht(ontvanger)
        val vanB = vanA.copy(magazijnId = "00000001003214345001", onderwerp = "van B")
        meldAan(vanA)
        meldAan(vanB)

        volgend.wachtTot { items -> items.count { it is SessieGebeurtenis.BerichtBijgekomen } == 2 }
        assertEquals(
            listOf(SessieGebeurtenis.BerichtBijgekomen(vanA), SessieGebeurtenis.BerichtBijgekomen(vanB)),
            volgend.zonderHartslag().drop(1),
        )
    }

    @Test
    fun `een melding waarvan het bericht al weg is, wordt overgeslagen`() {
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }

        aanmeldingen.meld(BerichtenCache.cacheKey(ontvanger), BerichtSleutel("00000001003214345000", UUID.randomUUID()), Berichtwijziging.BIJGEKOMEN).await().indefinitely()

        assertEquals(listOf(SessieGebeurtenis.VolgenGestart), volgend.zonderHartslag())
    }

    @ParameterizedTest(name = "status={0}, map={1}")
    @CsvSource("gelezen,", "ongelezen,Belasting", ",Archief", nullValues = [""])
    fun `een gewijzigd bericht komt door met de status en map uit de cache`(status: String?, map: String?) {
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }
        val bijgewerkt = bericht(ontvanger).copy(status = status?.let(Leesstatus::fromWire), map = map)
        cache.createBericht(bijgewerkt, ontvanger).await().indefinitely()

        volger.meld(ontvanger, bijgewerkt.sleutel, Berichtwijziging.GEWIJZIGD).await().indefinitely()

        volgend.wachtTot { items -> items.any { it is SessieGebeurtenis.BerichtGewijzigd } }
        assertEquals(
            SessieGebeurtenis.BerichtGewijzigd(bijgewerkt.magazijnId, bijgewerkt.berichtId, bijgewerkt.status, map),
            volgend.zonderHartslag().last(),
        )
    }

    @Test
    fun `een gewijzigd bericht dat al weg is, wordt overgeslagen`() {
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }

        volger.meld(ontvanger, BerichtSleutel("00000001003214345000", UUID.randomUUID()), Berichtwijziging.GEWIJZIGD).await().indefinitely()

        assertEquals(listOf(SessieGebeurtenis.VolgenGestart), volgend.zonderHartslag())
    }

    @Test
    fun `een verwijderd bericht komt door met alleen zijn sleutel, zonder de cache te lezen`() {
        // Het bericht staat na het verwijderen niet meer in de cache; er valt niets te lezen.
        val nietLezendeCache = object : BerichtenCache by cache {
            override fun getById(sleutel: BerichtSleutel, ontvanger: Identificatienummer): Uni<Bericht?> =
                fail("een verwijdering hoort de cache niet te lezen")
        }
        val volgerZonderLezen = SessieVolger(nietLezendeCache, aanmeldingen, sessies, HARTSLAG, MAX_DUUR, LEES_TIMEOUT)
        startSessie(ontvanger)
        val volgend = volgerZonderLezen.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))
        volgend.wachtTot { it.isNotEmpty() }
        val sleutel = BerichtSleutel("00000001003214345000", UUID.randomUUID())

        volger.meld(ontvanger, sleutel, Berichtwijziging.VERWIJDERD).await().indefinitely()

        volgend.wachtTot { items -> items.any { it is SessieGebeurtenis.BerichtVerwijderd } }
        assertEquals(SessieGebeurtenis.BerichtVerwijderd(sleutel.magazijnId, sleutel.berichtId), volgend.zonderHartslag().last())
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Berichtwijziging::class)
    internal fun `een melding in de sessie van een andere ontvanger komt niet door`(wijziging: Berichtwijziging) {
        startSessie(ontvanger)
        startSessie(ander)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }
        val vanAnder = bericht(ander)
        cache.createBericht(vanAnder, ander).await().indefinitely()

        volger.meld(ander, vanAnder.sleutel, wijziging).await().indefinitely()

        assertEquals(listOf(SessieGebeurtenis.VolgenGestart), volgend.zonderHartslag())
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Berichtwijziging::class, names = ["BIJGEKOMEN", "GEWIJZIGD"])
    internal fun `een melding met de sleutel van andermans bericht geeft dat bericht niet door`(wijziging: Berichtwijziging) {
        // De luisteraars kiest het kanaal op de eigen cacheKey; dat de inhoud van de eigen ontvanger
        // is, controleert pas het lezen. Status en map van andermans bericht horen hier niet te komen.
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }
        val vanAnder = bericht(ander).copy(status = Leesstatus.GELEZEN, map = "Belasting")
        cache.createBericht(vanAnder, ander).await().indefinitely()

        volger.meld(ontvanger, vanAnder.sleutel, wijziging).await().indefinitely()

        assertEquals(listOf(SessieGebeurtenis.VolgenGestart), volgend.zonderHartslag())
    }

    @Test
    fun `een lezing die niet antwoordt, breekt de stream af in plaats van de latere meldingen op te houden`() {
        val hangendeCache = object : BerichtenCache by cache {
            override fun getById(sleutel: BerichtSleutel, ontvanger: Identificatienummer): Uni<Bericht?> = Uni.createFrom().nothing()
        }
        val volgerMetHangendeLezing = SessieVolger(hangendeCache, aanmeldingen, sessies, HARTSLAG, MAX_DUUR, Duration.ofMillis(200))
        startSessie(ontvanger)
        val volgend = volgerMetHangendeLezing.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))
        volgend.wachtTot { it.isNotEmpty() }

        volger.meld(ontvanger, BerichtSleutel("00000001003214345000", UUID.randomUUID()), Berichtwijziging.GEWIJZIGD).await().indefinitely()

        volgend.awaitFailure(Duration.ofSeconds(5))
        assertTrue(volgend.failure is java.util.concurrent.TimeoutException, "fout: ${volgend.failure}")
        wachtTotAfgemeld(BerichtenCache.cacheKey(ontvanger))
    }

    @ParameterizedTest(name = "lees-timeout {0}")
    @ValueSource(strings = ["PT0S", "PT-1S"])
    fun `een lees-timeout van nul of minder weigert te starten`(leesTimeout: String) {
        val fout = assertThrows<IllegalArgumentException> {
            SessieVolger(cache, aanmeldingen, sessies, HARTSLAG, MAX_DUUR, Duration.parse(leesTimeout))
        }

        assertTrue(fout.message!!.contains("berichtensessiecache.volg-lees-timeout"), fout.message)
    }

    @Test
    fun `gebeurtenissen komen in de volgorde van melden, ook als het lezen van een eerdere trager is`() {
        // Twee tabbladen markeren kort na elkaar: kwam het tweede antwoord vóór het eerste, dan bleef
        // het scherm op de oude waarde staan.
        val traag = bericht(ontvanger)
        val vertragendeCache = object : BerichtenCache by cache {
            override fun getById(sleutel: BerichtSleutel, ontvanger: Identificatienummer): Uni<Bericht?> {
                val lezing = cache.getById(sleutel, ontvanger)

                return if (sleutel == traag.sleutel) lezing.onItem().delayIt().by(Duration.ofMillis(300)) else lezing
            }
        }
        val volgerMetVertraging = SessieVolger(vertragendeCache, aanmeldingen, sessies, HARTSLAG, MAX_DUUR, LEES_TIMEOUT)
        startSessie(ontvanger)
        cache.createBericht(traag, ontvanger).await().indefinitely()
        val snelGelezen = bericht(ontvanger).copy(status = Leesstatus.GELEZEN)
        cache.createBericht(snelGelezen, ontvanger).await().indefinitely()
        val weg = BerichtSleutel("00000001003214345000", UUID.randomUUID())
        val volgend = volgerMetVertraging.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))
        volgend.wachtTot { it.isNotEmpty() }

        volger.meld(ontvanger, traag.sleutel, Berichtwijziging.BIJGEKOMEN).await().indefinitely()
        volger.meld(ontvanger, snelGelezen.sleutel, Berichtwijziging.GEWIJZIGD).await().indefinitely()
        volger.meld(ontvanger, weg, Berichtwijziging.VERWIJDERD).await().indefinitely()

        volgend.wachtTot { items -> items.any { it is SessieGebeurtenis.BerichtVerwijderd } }
        assertEquals(
            listOf(
                SessieGebeurtenis.VolgenGestart,
                SessieGebeurtenis.BerichtBijgekomen(traag),
                SessieGebeurtenis.BerichtGewijzigd(snelGelezen.magazijnId, snelGelezen.berichtId, Leesstatus.GELEZEN, null),
                SessieGebeurtenis.BerichtVerwijderd(weg.magazijnId, weg.berichtId),
            ),
            volgend.zonderHartslag(),
        )
    }

    @Test
    fun `een leesfout op een gewijzigd bericht breekt de stream af`() {
        val falendeCache = object : BerichtenCache by cache {
            override fun getById(sleutel: BerichtSleutel, ontvanger: Identificatienummer): Uni<Bericht?> =
                Uni.createFrom().failure(IllegalStateException("redis weg"))
        }
        val volgerMetFout = SessieVolger(falendeCache, aanmeldingen, sessies, HARTSLAG, MAX_DUUR, LEES_TIMEOUT)
        startSessie(ontvanger)
        val volgend = volgerMetFout.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))
        volgend.wachtTot { it.isNotEmpty() }

        volger.meld(ontvanger, BerichtSleutel("00000001003214345000", UUID.randomUUID()), Berichtwijziging.GEWIJZIGD).await().indefinitely()

        volgend.awaitFailure()
        wachtTotAfgemeld(BerichtenCache.cacheKey(ontvanger))
    }

    @Test
    fun `de hartslag controleert de gevolgde sessie zonder hem te verlengen en meldt zich zolang die loopt`() {
        startSessie(ontvanger)

        val volgend = snel.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))

        volgend.wachtTot { it.size >= 3 }
        assertEquals(listOf(SessieGebeurtenis.Hartslag, SessieGebeurtenis.Hartslag), volgend.items.drop(1).take(2))
        assertTrue(sessies.lezingen.size >= 3, "gelezen: ${sessies.lezingen}")
        assertTrue(sessies.lezingen.all { it == (SESSIE to ontvanger) }, "gelezen: ${sessies.lezingen}")
        // Een open connection is geen activiteit van de gebruiker: de stream verlengt de sessie nooit.
        assertEquals(emptyList<Pair<String, Identificatienummer>>(), sessies.aanrakingen.toList())
    }

    @Test
    fun `volgen eindigt met SessieVerlopen nadat de sessie elders is beëindigd`() {
        startSessie(ontvanger)
        val volgend = snel.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))
            .also { it.wachtTot { items -> items.isNotEmpty() } }

        sessies.lopend.remove(SESSIE to ontvanger)

        volgend.awaitCompletion(Duration.ofSeconds(5))
        assertEquals(SessieGebeurtenis.SessieVerlopen, volgend.items.last())
        wachtTotAfgemeld(BerichtenCache.cacheKey(ontvanger))
    }

    @Test
    fun `een andere lopende sessie houdt de gevolgde niet in leven`() {
        // De hartslag gaat over precies deze sessie van precies deze ontvanger: een tweede tabblad
        // dat nog ingelogd is, of dezelfde id bij een ander, verlengt hem niet.
        startSessie(ontvanger)
        sessies.lopend += ANDERE_SESSIE to ontvanger
        sessies.lopend += SESSIE to ander
        val volgend = snel.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))
            .also { it.wachtTot { items -> items.isNotEmpty() } }

        sessies.lopend.remove(SESSIE to ontvanger)

        volgend.awaitCompletion(Duration.ofSeconds(5))
        assertEquals(SessieGebeurtenis.SessieVerlopen, volgend.items.last())
    }

    @Test
    fun `is de sessie bij het starten al weg, dan is SessieVerlopen het enige item`() {
        // De facade controleert de sessie vóór de stream; dit is het geval dat ze daarna, maar vóór
        // VolgenGestart, eindigt. Ook dan gaat het om precies deze sessie.
        sessies.lopend += ANDERE_SESSIE to ontvanger
        sessies.lopend += SESSIE to ander

        val volgend = volg(ontvanger)

        volgend.awaitCompletion()
        assertEquals(listOf(SessieGebeurtenis.SessieVerlopen), volgend.items)
        wachtTotAfgemeld(BerichtenCache.cacheKey(ontvanger))
    }

    @Test
    fun `mislukt de controle op een hartslag, dan breekt de stream af in plaats van SessieVerlopen te melden`() {
        // Een storing is geen verlopen sessie: SessieVerlopen zou de gebruiker laten uitloggen. Een
        // hartslag melden toont een levende sessie die intussen afloopt. Afbreken laat de afnemer
        // opnieuw verbinden, en die krijgt dan een eerlijke 503.
        val fout = IllegalStateException("EVAL geweigerd")
        startSessie(ontvanger)
        // De controle bij het starten slaagt nog; de eerste hartslag niet.
        sessies.leesFoutNa(1, fout)

        val volgend = snel.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))

        volgend.awaitFailure(Duration.ofSeconds(5))
        assertEquals(fout, volgend.failure)
        assertEquals(listOf(SessieGebeurtenis.VolgenGestart), volgend.items, "geen hartslag of SessieVerlopen na een mislukte controle")
        wachtTotAfgemeld(BerichtenCache.cacheKey(ontvanger))
    }

    @Test
    fun `valt het doorgeven weg, dan eindigt de stream met die fout`() {
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }
        val fout = IllegalStateException("abonnement weg")

        aanmeldingen.valWeg(fout)

        volgend.awaitFailure()
        assertEquals(fout, volgend.failure)
    }

    @Test
    fun `stopt de pod, dan eindigt de stream zonder fout en zonder SessieVerlopen`() {
        // Een rolling update is geen storing: de afnemer verbindt opnieuw, net als na de maximale duur.
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }

        aanmeldingen.stop()

        volgend.awaitCompletion()
        assertEquals(SessieGebeurtenis.VolgenGestart, volgend.items.first())
        assertFalse(SessieGebeurtenis.SessieVerlopen in volgend.items, "de sessie loopt nog: ${volgend.items}")
    }

    @Test
    fun `stopt de pod nog vóór VolgenGestart, dan eindigt de stream leeg en zonder fout`() {
        // "Hoogstens één VolgenGestart": dit is het geval met nul. De afnemer verbindt opnieuw.
        startSessie(ontvanger)
        aanmeldingen.actiefHangt = true
        val volgend = volg(ontvanger)

        aanmeldingen.stop()

        volgend.awaitCompletion()
        assertEquals(emptyList<SessieGebeurtenis>(), volgend.items)
    }

    @Test
    fun `lukt de activering niet, dan breekt de stream af zonder VolgenGestart`() {
        // VolgenGestart zegt tegen de afnemer "lees nu de lijst, vanaf hier krijg je alles". Komt het
        // toch zonder werkend abonnement, dan wacht hij daarna tot de maximale duur op berichten
        // die nooit komen.
        startSessie(ontvanger)
        val fout = IllegalStateException("abonnement niet rond")
        aanmeldingen.actiefFout = fout

        val volgend = volg(ontvanger)

        volgend.awaitFailure()
        assertEquals(fout, volgend.failure)
        assertEquals(emptyList<SessieGebeurtenis>(), volgend.items)
        assertEquals(0, aanmeldingen.aantalLuisteraars(BerichtenCache.cacheKey(ontvanger)), "de luisteraar hoort afgemeld te zijn")
    }

    @Test
    fun `een leesfout op een aangemeld bericht breekt de stream af`() {
        val falendeCache = object : BerichtenCache by cache {
            override fun getById(sleutel: BerichtSleutel, ontvanger: Identificatienummer): Uni<Bericht?> =
                Uni.createFrom().failure(IllegalStateException("redis weg"))
        }

        val volgerMetFout = SessieVolger(falendeCache, aanmeldingen, sessies, HARTSLAG, MAX_DUUR, LEES_TIMEOUT)
        startSessie(ontvanger)
        val volgend = volgerMetFout.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))
        volgend.wachtTot { it.isNotEmpty() }

        aanmeldingen.meld(BerichtenCache.cacheKey(ontvanger), BerichtSleutel("00000001003214345000", UUID.randomUUID()), Berichtwijziging.BIJGEKOMEN).await().indefinitely()

        volgend.awaitFailure()
    }

    @Test
    fun `een gesloten berichtenbox luistert niet meer mee`() {
        startSessie(ontvanger)
        val volgend = volg(ontvanger).also { it.wachtTot { items -> items.isNotEmpty() } }
        val cacheKey = BerichtenCache.cacheKey(ontvanger)
        assertEquals(1, aanmeldingen.aantalLuisteraars(cacheKey))

        volgend.cancel()

        assertEquals(0, aanmeldingen.aantalLuisteraars(cacheKey))
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Berichtwijziging::class)
    internal fun `meld meldt onder de cacheKey van de ontvanger, met de soort wijziging`(wijziging: Berichtwijziging) {
        val sleutel = BerichtSleutel("00000001003214345000", UUID.randomUUID())

        volger.meld(ontvanger, sleutel, wijziging).await().indefinitely()

        assertEquals(listOf(Triple(BerichtenCache.cacheKey(ontvanger), sleutel, wijziging)), aanmeldingen.meldingen)
    }

    @ParameterizedTest(name = "hartslag {0}")
    @ValueSource(strings = ["PT0S", "PT-1S"])
    fun `een hartslag van nul of minder weigert te starten`(hartslag: String) {
        val fout = assertThrows<IllegalArgumentException> {
            SessieVolger(cache, aanmeldingen, sessies, Duration.parse(hartslag), MAX_DUUR, LEES_TIMEOUT)
        }

        assertTrue(fout.message!!.contains("moet groter zijn dan 0"), fout.message)
    }

    @Test
    fun `na de maximale duur eindigt de stream zonder SessieVerlopen, zodat de afnemer opnieuw verbindt`() {
        startSessie(ontvanger)
        val kort = SessieVolger(cache, aanmeldingen, sessies, SNELLE_HARTSLAG, Duration.ofMillis(700), LEES_TIMEOUT)

        val volgend = kort.volg(ontvanger, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))

        volgend.awaitCompletion(Duration.ofSeconds(5))
        assertTrue(SessieGebeurtenis.SessieVerlopen !in volgend.items)
        wachtTotAfgemeld(BerichtenCache.cacheKey(ontvanger))
    }

    @ParameterizedTest(name = "max-duur {0}")
    @ValueSource(strings = ["PT30S", "PT1S"])
    fun `een maximale duur die niet boven de hartslag ligt, weigert te starten`(maxDuur: String) {
        val fout = assertThrows<IllegalArgumentException> {
            SessieVolger(cache, aanmeldingen, sessies, HARTSLAG, Duration.parse(maxDuur), LEES_TIMEOUT)
        }

        assertTrue(fout.message!!.contains("berichtensessiecache.volg-max-duur"))
    }

    private fun volg(wie: Identificatienummer): AssertSubscriber<SessieGebeurtenis> =
        volger.volg(wie, SESSIE).subscribe().withSubscriber(AssertSubscriber.create(Long.MAX_VALUE))

    private fun AssertSubscriber<SessieGebeurtenis>.zonderHartslag() = items.filterNot { it == SessieGebeurtenis.Hartslag }

    /**
     * `awaitItems(n)` faalt zodra er méér dan `n` items zijn, en op een trage runner kan er al een
     * volgend item binnen zijn. Hier telt alleen of de voorwaarde op enig moment waar wordt.
     */
    private fun AssertSubscriber<SessieGebeurtenis>.wachtTot(voorwaarde: (List<SessieGebeurtenis>) -> Boolean) =
        wachtOp({ "voorwaarde niet gehaald binnen 5 s; items: $items" }) { voorwaarde(items) }

    /**
     * De emitter meldt het einde aan de afnemer vóórdat hij `onTermination` draait, en daar zit de
     * afmelding. Eindigt de stream op een andere thread dan die van de test, dan is de luisteraar
     * direct na `awaitCompletion` of `awaitFailure` nog niet per se afgemeld.
     */
    private fun wachtTotAfgemeld(cacheKey: String) =
        wachtOp({ "luisteraar niet afgemeld binnen 5 s; nog ${aanmeldingen.aantalLuisteraars(cacheKey)}" }) {
            aanmeldingen.aantalLuisteraars(cacheKey) == 0
        }

    private fun wachtOp(melding: () -> String, voorwaarde: () -> Boolean) {
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()

        while (!voorwaarde()) {
            if (System.nanoTime() >= deadline) fail<Unit>(melding())

            Thread.sleep(10)
        }
    }

    private fun startSessie(wie: Identificatienummer) {
        sessies.lopend += SESSIE to wie
    }

    private fun meldAan(bericht: Bericht) {
        cache.createBericht(bericht, bericht.ontvanger).await().indefinitely()
        volger.meld(bericht.ontvanger, bericht.sleutel, Berichtwijziging.BIJGEKOMEN).await().indefinitely()
    }

    private fun bericht(wie: Identificatienummer) = Bericht(
        berichtId = UUID.randomUUID(),
        afzender = "00000001003214345000",
        afzenderNaam = "Magazijn A",
        ontvanger = wie,
        onderwerp = "Nieuw bericht",
        publicatietijdstip = Instant.parse("2026-09-21T10:00:00Z"),
        magazijnId = "00000001003214345000",
        aantalBijlagen = 0,
    )

    /** Lopende sessies in het geheugen; een sessie loopt tot de test hem weghaalt. */
    private class GeheugenSessieRegister : SessieRegister {
        val lopend: MutableSet<Pair<String, Identificatienummer>> = ConcurrentHashMap.newKeySet()
        val lezingen: MutableList<Pair<String, Identificatienummer>> = Collections.synchronizedList(mutableListOf())
        val aanrakingen: MutableList<Pair<String, Identificatienummer>> = Collections.synchronizedList(mutableListOf())

        @Volatile
        private var fout: Throwable? = null

        @Volatile
        private var foutNa = Int.MAX_VALUE

        /** Na [aantal] geslaagde controles faalt elke volgende met [fout]. */
        fun leesFoutNa(aantal: Int, fout: Throwable) {
            this.fout = fout
            foutNa = aantal
        }

        override fun lees(sessieId: String, ontvanger: Identificatienummer): Uni<SessieGeldigheid?> {
            lezingen += sessieId to ontvanger
            val storing = fout?.takeIf { lezingen.size > foutNa }

            return storing?.let { Uni.createFrom().failure(it) }
                ?: Uni.createFrom().item(GELDIGHEID.takeIf { (sessieId to ontvanger) in lopend })
        }

        override fun raak(sessieId: String, ontvanger: Identificatienummer): Uni<SessieGeldigheid?> {
            aanrakingen += sessieId to ontvanger

            return Uni.createFrom().item(GELDIGHEID.takeIf { (sessieId to ontvanger) in lopend })
        }

        override fun start(ontvanger: Identificatienummer, plafond: Instant?): Uni<StartUitkomst> = throw UnsupportedOperationException()

        override fun beeindig(sessieId: String, ontvanger: Identificatienummer): Uni<SessieEinde> = throw UnsupportedOperationException()

        override fun heeftSessieGestartVoor(ontvanger: Identificatienummer, moment: Instant): Uni<Boolean> =
            throw UnsupportedOperationException()

        override fun nu(): Uni<Instant> = throw UnsupportedOperationException()

        override fun ruimOpZonderSessie(ontvanger: Identificatienummer): Uni<Boolean> = throw UnsupportedOperationException()

        override fun markeerVoorVeeg(ontvanger: Identificatienummer): Uni<Unit> = throw UnsupportedOperationException()

        override fun verlopen(max: Int): Uni<List<VeegKandidaat>> = throw UnsupportedOperationException()

        override fun veeg(kenmerk: String): Uni<Boolean> = throw UnsupportedOperationException()

        override fun stelUit(kenmerk: String): Uni<Unit> = throw UnsupportedOperationException()

        override fun aantalOntvangersMetSessie(): Uni<Long> = throw UnsupportedOperationException()
    }

    private companion object {
        val HARTSLAG: Duration = Duration.ofSeconds(30)
        val SNELLE_HARTSLAG: Duration = Duration.ofMillis(200)
        val MAX_DUUR: Duration = Duration.ofMinutes(1)
        val LEES_TIMEOUT: Duration = Duration.ofSeconds(5)

        const val SESSIE = "sessie-van-deze-berichtenbox"
        const val ANDERE_SESSIE = "sessie-van-een-ander-tabblad"

        val GELDIGHEID = SessieGeldigheid(Instant.parse("2026-09-21T10:15:00Z"), Instant.parse("2026-09-21T22:00:00Z"))
    }
}
