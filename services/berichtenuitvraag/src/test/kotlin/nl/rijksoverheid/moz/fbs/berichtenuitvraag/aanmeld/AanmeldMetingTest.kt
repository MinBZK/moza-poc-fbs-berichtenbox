package nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.quarkus.vertx.http.runtime.CurrentVertxRequest
import io.quarkus.vertx.http.runtime.filters.Filters
import io.vertx.core.AsyncResult
import io.vertx.core.Handler
import io.vertx.core.http.HttpMethod
import io.vertx.ext.web.RoutingContext
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld.AanmeldMeting.Uitkomst
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld.AanmeldMeting.Verwerking
import nl.rijksoverheid.moz.fbs.berichtenuitvraag.aanmeld.AanmeldMeting.Weigering
import nl.rijksoverheid.moz.fbs.kern.identificatie.Oin
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijninschrijving
import nl.rijksoverheid.moz.fbs.magazijnregister.Magazijnregister
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.net.URI

/**
 * De meting zonder HTTP-laag: de reeksen bij de start, welke verzoeken tellen, en wat via HTTP lastig uit
 * te lokken is (een weggevallen connection, een storing ná de verwerking).
 */
class AanmeldMetingTest {

    private val registry = SimpleMeterRegistry()

    private val verzoek = mockk<CurrentVertxRequest>()

    @ParameterizedTest
    @ValueSource(ints = [0, 1, 3])
    fun `elke reeks staat vanaf de start op 0, ook voor een onbekende afzender`(aantal: Int) {
        val oins = OINS.take(aantal)

        start(oins)

        assertEquals((oins + "onbekend").toSet(), tellers("fbs.aanmelding").map { it.id.getTag("afzender") }.toSet())
        assertEquals((aantal + 1) * Uitkomst.entries.size, tellers("fbs.aanmelding").size)
        assertEquals(Weigering.entries.map { it.label }.toSet(), tellers("fbs.aanmelding.geweigerd").map { it.id.getTag("reden") }.toSet())
        assertEquals(Verwerking.entries.map { it.label }.toSet(), tellers("fbs.aanmelding.geaccepteerd").map { it.id.getTag("verwerking") }.toSet())
        assertEquals(1, tellers("fbs.aanmelding.doorgezet").size)
        assertEquals(0.0, registry.meters.sumOf { (it as Counter).count() })
    }

    @Test
    fun `een storing na het bijschrijven telt als mislukt`() {
        val meting = start(OINS)
        val lopend = Lopend(status = 500)

        meting.afzender(OINS[1])
        meting.geaccepteerd(Verwerking.BIJGESCHREVEN)
        lopend.beantwoord()

        assertEquals(mapOf(OINS[1] to "mislukt"), geteld())
        assertEquals(0.0, tellers("fbs.aanmelding.geaccepteerd").sumOf { it.count() })
    }

    @Test
    fun `een weggevallen connection telt als afgebroken, met de afzender`() {
        val meting = start(OINS)
        val lopend = Lopend(status = 200)

        meting.afzender(OINS[0])
        lopend.einde()

        assertEquals(mapOf(OINS[0] to "afgebroken"), geteld())
    }

    @Test
    fun `een beantwoord verzoek telt één keer`() {
        val meting = start(OINS)
        val lopend = Lopend(status = 202)

        meting.afzender(OINS[0])
        meting.geaccepteerd(Verwerking.GEEN_LIJST)
        lopend.beantwoord()
        lopend.einde()

        assertEquals(mapOf(OINS[0] to "geaccepteerd"), geteld())
        assertEquals(1.0, tellers("fbs.aanmelding").sumOf { it.count() })
        assertEquals(1.0, tellers("fbs.aanmelding.geaccepteerd").sumOf { it.count() })
    }

    // Anders ziet een magazijn bij weinig verkeer aan zijn eigen reeks of een ontvanger ingelogd is.
    @Test
    fun `geen reeks draagt de afzender én wat er met de aanmelding gebeurde`() {
        start(OINS)

        val metAfzender = registry.meters.filter { it.id.getTag("afzender") != null }

        assertEquals(setOf("afzender", "uitkomst"), metAfzender.flatMap { it.id.tags }.map { it.key }.toSet())
        assertEquals(
            setOf("geaccepteerd", "geweigerd", "mislukt", "afgebroken"),
            metAfzender.map { it.id.getTag("uitkomst") }.toSet(),
        )
    }

    @ParameterizedTest
    @CsvSource(
        "POST, /api/v1/aanmeldingen, 1",
        "POST, /api/v1/aanmeldingen/, 1",
        "POST, /api/v1/aanmeldingen;a=b, 1",
        "GET, /api/v1/aanmeldingen, 0",
        "POST, /api/v1/aanmeldingen/x, 0",
        "POST, /api/v1/sessies, 0",
    )
    fun `alleen een aanmelding telt`(methode: String, pad: String, verwacht: Double) {
        start(OINS)

        val lopend = Lopend(status = 415, methode = methode, pad = pad)
        lopend.beantwoord()

        assertEquals(verwacht, tellers("fbs.aanmelding").sumOf { it.count() })
    }

    private lateinit var filters: Filters

    private fun start(oins: List<String>): AanmeldMeting {
        val register = mockk<Magazijnregister>()
        every { register.alle() } returns oins.map { Magazijninschrijving(Oin(it), URI("http://localhost"), "Naam $it") }

        filters = Filters()

        return AanmeldMeting(registry, register, verzoek).also { it.registreer(filters) }
    }

    private fun tellers(naam: String) = registry.find(naam).counters()

    private fun geteld() = tellers("fbs.aanmelding").filter { it.count() > 0 }
        .associate { it.id.getTag("afzender") to it.id.getTag("uitkomst") }

    /** Een verzoek dat door de filter ging en waarvan de test het einde bepaalt. */
    private inner class Lopend(status: Int, methode: String = "POST", pad: String = "/api/v1/aanmeldingen") {

        private val gegevens = mutableMapOf<String, Any?>()
        private val bijHeaders = mutableListOf<Handler<Void?>>()
        private val bijEinde = mutableListOf<Handler<AsyncResult<Void>>>()

        init {
            val context = mockk<RoutingContext>(relaxed = true)
            every { context.request().method() } returns HttpMethod.valueOf(methode)
            every { context.normalizedPath() } returns pad
            every { context.response().statusCode } returns status
            every { context.get<Any?>(any<String>()) } answers { gegevens[firstArg()] }

            every { context.put(any(), any()) } answers {
                gegevens[firstArg()] = secondArg()
                context
            }

            every { context.addHeadersEndHandler(any()) } answers {
                bijHeaders += firstArg<Handler<Void?>>()
                1
            }

            every { context.addEndHandler(any()) } answers {
                bijEinde += firstArg<Handler<AsyncResult<Void>>>()
                1
            }

            every { verzoek.current } returns context

            filters.filters.forEach { it.handler.handle(context) }
        }

        fun beantwoord() = bijHeaders.forEach { it.handle(null) }

        fun einde() = bijEinde.forEach { it.handle(mockk()) }
    }

    private companion object {
        val OINS = listOf("00000000000000100000", "00000001823288444000", "00000001003214345000")
    }
}
