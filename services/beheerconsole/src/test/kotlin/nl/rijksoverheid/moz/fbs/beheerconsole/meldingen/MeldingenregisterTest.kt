package nl.rijksoverheid.moz.fbs.beheerconsole.meldingen

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class MeldingenregisterTest {

    private val start = Instant.parse("2026-11-30T12:00:00Z")
    private val klok = VerstelbareKlok(start)
    private val register = Meldingenregister(klok, Duration.ofMinutes(5))

    private fun melding(
        id: String,
        actief: Boolean = true,
        begonnen: Instant = start,
        geeindigd: Instant? = null,
        labels: Map<String, String> = mapOf("alertname" to "MagazijnVerdwenen", "severity" to "critical", "magazijn" to "A"),
        annotaties: Map<String, String> = mapOf(
            "summary" to "weg",
            "description" to "kijk",
            "runbook_url" to "https://github.com/x#meldingen",
        ),
    ) = Meldingenregister.Binnenkomend(id, actief, labels, annotaties, begonnen, geeindigd)

    @Test
    fun `de lijst is volledig na de herhaaltermijn van Alertmanager`() {
        assertEquals(start.plus(Duration.ofMinutes(5)), register.volledigVanaf)
    }

    @Test
    fun `de hartslag is geen melding, maar het tijdstip ervan`() {
        val hartslag = melding("w1", labels = mapOf("alertname" to "Watchdog", "severity" to "none"))

        assertNull(register.laatsteHartslag)

        register.ontvang(listOf(hartslag, melding("a1")))

        assertEquals(start, register.laatsteHartslag)
        assertEquals(listOf("a1"), register.lijst().map { it.id })

        klok.nu = start.plusSeconds(60)
        register.ontvang(listOf(hartslag))
        assertEquals(start.plusSeconds(60), register.laatsteHartslag)

        // Een opgeloste hartslag (Prometheus valt weg) is geen teken van leven.
        klok.nu = start.plusSeconds(120)
        register.ontvang(listOf(hartslag.copy(actief = false)))
        assertEquals(start.plusSeconds(60), register.laatsteHartslag)
    }

    // Het register bewaart minder dan de webhook toelaat: anders houden 1000 meldingen op de maxima
    // van de spec meer dan 100 MiB vast.
    @Test
    fun `het register begrenst wat het per melding bewaart`() {
        val labels = (1..30).associate { "label$it" to "x".repeat(1000) } + ("alertname" to "X")
        val annotaties = mapOf(
            "summary" to "s".repeat(4000),
            "description" to "d".repeat(4000),
            "runbook_url" to "https://" + "h".repeat(3000),
        )

        register.ontvang(listOf(melding("a1", labels = labels, annotaties = annotaties)))

        val m = register.lijst().single()

        assertEquals(Meldingenregister.MAX_LABELS, m.labels.size)
        assertTrue(m.labels.values.all { it.length == Meldingenregister.MAX_LABELWAARDE })
        assertEquals(Meldingenregister.MAX_SAMENVATTING, m.samenvatting?.length)
        assertEquals(Meldingenregister.MAX_BESCHRIJVING, m.beschrijving?.length)
        assertNull(m.handleiding)
    }

    @Test
    fun `leeg geeft een lege lijst`() {
        register.ontvang(emptyList())

        assertEquals(emptyList<Meldingenregister.Melding>(), register.lijst())
    }

    @Test
    fun `een lopende melding met naam, ernst en de overige labels`() {
        register.ontvang(listOf(melding("a1")))

        val m = register.lijst().single()

        assertEquals("MagazijnVerdwenen", m.naam)
        assertEquals("critical", m.ernst)
        assertEquals(mapOf("magazijn" to "A"), m.labels)
        assertEquals("weg", m.samenvatting)
        assertEquals("kijk", m.beschrijving)
        assertEquals("https://github.com/x#meldingen", m.handleiding)
        assertTrue(m.actief)
        assertNull(m.opgelostOp)
        assertEquals(start, m.laatstOntvangenOp)
    }

    @Test
    fun `zonder alertname heet de melding onbekend`() {
        register.ontvang(listOf(melding("a1", labels = mapOf("omgeving" to "test"), annotaties = emptyMap())))

        val m = register.lijst().single()

        assertEquals("onbekend", m.naam)
        assertNull(m.ernst)
        assertNull(m.samenvatting)
    }

    // De link komt als href in het scherm.
    @ParameterizedTest
    @ValueSource(strings = ["javascript:alert(1)", "http://github.com/x", "//github.com/x", "data:text/html,x", ""])
    fun `een handleiding die geen https-adres is valt weg`(adres: String) {
        register.ontvang(listOf(melding("a1", annotaties = mapOf("runbook_url" to adres))))

        assertNull(register.lijst().single().handleiding)
    }

    @Test
    fun `herstel maakt de melding opgelost, met het tijdstip van Alertmanager`() {
        val einde = start.plusSeconds(300)

        register.ontvang(listOf(melding("a1")))
        register.ontvang(listOf(melding("a1", actief = false, geeindigd = einde)))

        val m = register.lijst().single()

        assertEquals(false, m.actief)
        assertEquals(einde, m.opgelostOp)
    }

    @Test
    fun `herstel zonder eindtijd gebruikt de ontvangsttijd`() {
        register.ontvang(listOf(melding("a1", actief = false)))

        assertEquals(start, register.lijst().single().opgelostOp)
    }

    // De lege datum van een lopende melding bij Alertmanager, en een eindtijd op of vóór het begin.
    @ParameterizedTest
    @ValueSource(strings = ["0001-01-01T00:00:00Z", "2026-11-30T11:59:59Z", "2026-11-30T12:00:00Z"])
    fun `herstel met een eindtijd die niet na het begin ligt gebruikt de ontvangsttijd`(einde: String) {
        klok.nu = start.plusSeconds(300)
        register.ontvang(listOf(melding("a1", actief = false, geeindigd = Instant.parse(einde))))

        assertEquals(start.plusSeconds(300), register.lijst().single().opgelostOp)
    }

    @Test
    fun `een melding die opnieuw afgaat is weer lopend`() {
        register.ontvang(listOf(melding("a1")))
        register.ontvang(listOf(melding("a1", actief = false, geeindigd = start.plusSeconds(60))))
        register.ontvang(listOf(melding("a1", begonnen = start.plusSeconds(600))))

        val m = register.lijst().single()

        assertTrue(m.actief)
        assertNull(m.opgelostOp)
        assertEquals(start.plusSeconds(600), m.begonnenOp)
    }

    @Test
    fun `eerst de lopende, dan de opgeloste, elk de nieuwste eerst`() {
        register.ontvang(
            listOf(
                melding("oud-lopend", begonnen = start.minusSeconds(600)),
                melding("nieuw-opgelost", actief = false, begonnen = start, geeindigd = start),
                melding("nieuw-lopend", begonnen = start),
                melding("oud-opgelost", actief = false, begonnen = start.minusSeconds(900), geeindigd = start),
            ),
        )

        assertEquals(listOf("nieuw-lopend", "oud-lopend", "nieuw-opgelost", "oud-opgelost"), register.lijst().map { it.id })
    }

    @Test
    fun `een opgeloste melding blijft een dag staan, een lopende blijft`() {
        register.ontvang(listOf(melding("opgelost", actief = false, geeindigd = start), melding("lopend")))

        klok.nu = start.plus(Duration.ofHours(24))
        assertEquals(2, register.lijst().size)

        klok.nu = start.plus(Duration.ofHours(24)).plusSeconds(1)
        assertEquals(listOf("lopend"), register.lijst().map { it.id })
    }

    @Test
    fun `boven het maximum gaan eerst de opgeloste weg, dan de lopende die het langst stil waren`() {
        register.ontvang(listOf(melding("opgelost", actief = false, geeindigd = start), melding("stil")))

        klok.nu = start.plusSeconds(60)
        register.ontvang((1 until Meldingenregister.MAXIMUM).map { melding("m$it") })

        val ids = register.lijst().map { it.id }

        assertEquals(Meldingenregister.MAXIMUM, ids.size)
        assertTrue("opgelost" !in ids)
        assertTrue("stil" in ids)

        klok.nu = start.plusSeconds(120)
        register.ontvang(listOf(melding("nog-een")))

        val daarna = register.lijst().map { it.id }

        assertEquals(Meldingenregister.MAXIMUM, daarna.size)
        assertTrue("stil" !in daarna)
        assertTrue("nog-een" in daarna)
    }

    private class VerstelbareKlok(var nu: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC

        override fun withZone(zone: java.time.ZoneId?): Clock = this

        override fun instant(): Instant = nu
    }
}
