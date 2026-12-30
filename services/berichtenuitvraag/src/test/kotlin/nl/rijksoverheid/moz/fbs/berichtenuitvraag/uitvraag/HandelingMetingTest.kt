package nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.vertx.http.runtime.CurrentVertxRequest
import io.quarkus.vertx.http.runtime.filters.Filters
import io.vertx.core.AsyncResult
import io.vertx.core.Handler
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag.HandelingMeting.Handeling
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.uitvraag.HandelingMeting.Uitkomst
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** De meting zonder HTTP-laag: welke verzoeken tellen, en wat via HTTP lastig uit te lokken is. */
class HandelingMetingTest {

    private val registry = SimpleMeterRegistry()

    private val verzoek = mockk<CurrentVertxRequest>()

    private val filters = Filters()

    private val meting = HandelingMeting(registry, verzoek).apply { registreer(filters) }

    @Test
    fun `elke reeks staat vanaf de start op 0`() {
        val timers = registry.find("fbs.handeling").timers()

        assertEquals(
            Handeling.entries.flatMap { handeling -> Uitkomst.entries.map { handeling.label to it.label } }.toSet(),
            timers.map { it.id.getTag("handeling") to it.id.getTag("uitkomst") }.toSet(),
        )
        assertEquals(0L, timers.sumOf { it.count() })
    }

    @ParameterizedTest
    @CsvSource(
        "GET, /$ID, bericht_openen",
        "PATCH, /$ID, status_wijzigen",
        "DELETE, /$ID, bericht_verwijderen",
        "GET, /$ID/bijlagen/$ID, bijlage_downloaden",
        "GET, /$ID/, bericht_openen",
        "HEAD, /$ID,",
        "HEAD, /$ID/bijlagen/$ID,",
        "DELETE, /$ID/bijlagen/$ID,",
        "GET, '',",
        "GET, /_ophalen,",
        "GET, /_volgen,",
        "GET, /_zoeken,",
        "GET, /geen-id,",
    )
    fun `alleen een handeling op één bericht telt`(methode: String, pad: String, handeling: String?) {
        Lopend(HttpMethod.valueOf(methode), "/api/v1/berichten$pad").beantwoord(200)

        assertEquals(if (handeling == null) emptyMap() else mapOf("$handeling geslaagd" to 1L), geteld())
    }

    @ParameterizedTest
    @CsvSource("200, geslaagd", "204, geslaagd", "401, geweigerd", "404, geweigerd", "410, geweigerd", "500, mislukt", "502, mislukt", "503, mislukt")
    fun `de status bepaalt de uitkomst, en een verzoek telt één keer`(status: Int, uitkomst: String) {
        val lopend = Lopend()

        lopend.beantwoord(status)
        lopend.einde()

        assertEquals(mapOf("bericht_openen $uitkomst" to 1L), geteld())
    }

    @Test
    fun `valt de afnemer weg vóór het antwoord, dan telt de handeling als afgebroken`() {
        Lopend().einde()

        assertEquals(mapOf("bericht_openen afgebroken" to 1L), geteld())
    }

    @Test
    fun `een wijziging van de map telt als verplaatsen`() {
        val lopend = Lopend(HttpMethod.PATCH)

        meting.verplaatst()
        lopend.beantwoord(200)

        assertEquals(mapOf("bericht_verplaatsen geslaagd" to 1L), geteld())
    }

    @ParameterizedTest
    @CsvSource("GESLAAGD, geslaagd", "MISLUKT, mislukt", "AFGEBROKEN, afgebroken")
    fun `een streamende bijlage telt pas als ze klaar is`(uitkomst: Uitkomst, label: String) {
        val lopend = Lopend(pad = BIJLAGE)
        val rondAf = meting.streamt(lopend.context)

        lopend.beantwoord(200)
        assertEquals(emptyMap<String, Long>(), geteld())

        rondAf(uitkomst)
        rondAf(Uitkomst.AFGEBROKEN)
        lopend.einde()

        assertEquals(mapOf("bijlage_downloaden $label" to 1L), geteld())
    }

    // Het logboek kan nog falen nadat de stream klaarstond; het antwoord is dan een gewone 500.
    @Test
    fun `een foutantwoord telt meteen, ook als er een stream klaarstond`() {
        val lopend = Lopend(pad = BIJLAGE)
        val rondAf = meting.streamt(lopend.context)

        lopend.beantwoord(500)
        rondAf(Uitkomst.AFGEBROKEN)

        assertEquals(mapOf("bijlage_downloaden mislukt" to 1L), geteld())
    }

    @Test
    fun `een HEAD-verzoek op een grote bijlage telt niet`() {
        val lopend = Lopend(HttpMethod.HEAD, BIJLAGE)

        meting.streamt(lopend.context)(Uitkomst.AFGEBROKEN)

        assertEquals(emptyMap<String, Long>(), geteld())
    }

    private fun geteld(): Map<String, Long> = registry.find("fbs.handeling").timers()
        .filter { it.count() > 0 }
        .associate { "${it.id.getTag("handeling")} ${it.id.getTag("uitkomst")}" to it.count() }

    /** Een verzoek dat door het filter is gegaan; de test bepaalt wanneer het antwoord vertrekt en eindigt. */
    private inner class Lopend(methode: HttpMethod = HttpMethod.GET, pad: String = "/api/v1/berichten/$ID") {
        private val waarden = mutableMapOf<String, Any?>()
        private val bijHeaders = mutableListOf<Handler<Void>>()
        private val bijEinde = mutableListOf<Handler<AsyncResult<Void>>>()

        val context = mockk<RoutingContext>(relaxed = true) {
            every { request().method() } returns methode
            every { normalizedPath() } returns pad

            every { put(any(), any()) } answers {
                waarden[firstArg()] = secondArg()
                self as RoutingContext
            }

            every { get<Any?>(any()) } answers { waarden[firstArg()] }

            every { addHeadersEndHandler(any()) } answers {
                bijHeaders.add(firstArg())
                1
            }

            every { addEndHandler(any()) } answers {
                bijEinde.add(firstArg())
                1
            }
        }

        init {
            every { verzoek.current } returns context
            filters.filters.single().handler.handle(context)
            verify(exactly = 1) { context.next() }
        }

        fun beantwoord(status: Int) {
            every { context.response().statusCode } returns status
            bijHeaders.forEach { it.handle(null) }
        }

        fun einde() = bijEinde.forEach { it.handle(null) }
    }

    private companion object {
        const val ID = "11111111-2222-3333-4444-555555555555"

        const val BIJLAGE = "/api/v1/berichten/$ID/bijlagen/$ID"
    }
}
