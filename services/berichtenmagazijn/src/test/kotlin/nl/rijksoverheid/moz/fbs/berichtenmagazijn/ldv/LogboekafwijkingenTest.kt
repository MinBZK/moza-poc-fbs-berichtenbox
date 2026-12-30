package nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv

import io.mockk.every
import io.mockk.mockk
import io.quarkus.runtime.ShutdownEvent
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekMeting.Waarschuwing
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class LogboekafwijkingenTest {

    private val nu = Instant.parse("2026-12-30T10:00:00Z")
    private val bewaard = mutableListOf<Logboekafwijking>()

    /** Hoeveel keer schrijven nog lukt. */
    private var ruimte = Int.MAX_VALUE

    private val opslag = mockk<LogboekafwijkingOpslag> {
        every { bewaar(any()) } answers {
            check(ruimte > 0) { "database weg, met 999993653 erin" }
            ruimte--
            bewaard += firstArg<Logboekafwijking>()
        }
    }

    private val afwijkingen = Logboekafwijkingen(opslag, Clock.fixed(nu, ZoneOffset.UTC))

    private fun meld(vararg betreft: String) = betreft.forEach { afwijkingen.meld(Waarschuwing.OPSLAG_ONZEKER, it) }

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3])
    fun `elk geval gaat precies een keer naar de database, op volgorde`(aantal: Int) {
        val verwacht = List(aantal) { Logboekafwijking(nu, Waarschuwing.OPSLAG_ONZEKER, "geval $it") }

        meld(*verwacht.map { it.betreft }.toTypedArray())
        assertEquals(emptyList<Logboekafwijking>(), bewaard, "melden wacht niet op de database")

        repeat(2) { afwijkingen.bewaar() }

        assertEquals(verwacht, bewaard)
    }

    @Test
    fun `zolang de database weg is, blijven de gevallen wachten, met een waarschuwing per storing`() {
        ruimte = 1
        meld("a", "b", "c")

        val log = Logvanger().use {
            repeat(3) { afwijkingen.bewaar() }
            it.tekst()
        }

        assertEquals(listOf("a"), bewaard.map { it.betreft })
        assertEquals(1, Regex("2 logboekafwijkingen nog niet bewaard").findAll(log).count(), log)
        assertFalse("999993653" in log, log)

        ruimte = Int.MAX_VALUE
        afwijkingen.bewaar()
        assertEquals(listOf("a", "b", "c"), bewaard.map { it.betreft })

        ruimte = 0
        meld("d")

        val volgende = Logvanger().use {
            afwijkingen.bewaar()
            it.tekst()
        }

        assertTrue("1 logboekafwijkingen nog niet bewaard" in volgende, volgende)
    }

    @Test
    fun `is de wachtrij vol, dan staat het geval in de log, en blijven de oudere staan`() {
        repeat(Logboekafwijkingen.MAX_WACHTEND) { meld("geval $it") }

        val log = Logvanger().use {
            meld("te veel")
            it.tekst()
        }

        assertTrue("${Logboekafwijkingen.NIET_BEWAARD}: de wachtrij is vol" in log && "te veel" in log, log)

        afwijkingen.bewaar()
        assertEquals("geval 0", bewaard.first().betreft)
        assertEquals(Logboekafwijkingen.MAX_WACHTEND, bewaard.size)
    }

    @Test
    fun `een lange omschrijving past in de kolom`() {
        meld("x".repeat(Logboekafwijkingen.MAX_BETREFT + 1))
        afwijkingen.bewaar()

        assertEquals(Logboekafwijkingen.MAX_BETREFT, bewaard.single().betreft.length)
    }

    @Test
    fun `bij het stoppen gaat alsnog naar de database wat wacht`() {
        meld("a", "b")

        val log = Logvanger().use {
            afwijkingen.stop(ShutdownEvent())
            it.tekst()
        }

        assertEquals(2, bewaard.size)
        assertFalse(Logboekafwijkingen.NIET_BEWAARD in log, log)
    }

    @Test
    fun `lukt dat bij het stoppen niet, dan zegt de log hoeveel er ontbreken`() {
        ruimte = 0
        meld("a", "b")

        val log = Logvanger().use {
            afwijkingen.stop(ShutdownEvent())
            it.tekst()
        }

        assertTrue("${Logboekafwijkingen.NIET_BEWAARD}: 2 gevallen" in log, log)
    }
}
