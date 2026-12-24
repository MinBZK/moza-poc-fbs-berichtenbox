package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.mockk
import nl.mijnoverheidzakelijk.ldv.logboekdataverwerking.LogboekWriteException
import nl.mijnoverheidzakelijk.ldv.repository.SpanStorageException
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.ldv.LogboekMeting
import nl.rijksoverheid.moz.fbs.common.exception.Foutcode
import nl.rijksoverheid.moz.fbs.common.exception.Problem
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class AanleverfoutenTest {

    private val meting = SimpleMeterRegistry()

    @BeforeEach
    fun meet() {
        Metrics.globalRegistry.add(meting)
    }

    @AfterEach
    fun ruimOp() {
        Metrics.globalRegistry.remove(meting)
    }

    // De wrapper meldt een schrijffout van het logboek op twee manieren.
    @ParameterizedTest
    @MethodSource("logboekfouten")
    fun `weigert het logboek, dan is het een 503 die een keer meetelt`(fout: Exception) {
        val vooraf = LogboekMeting.geweigerdTeller(meting).count()

        val antwoord = Aanleverfouten(mockk()).antwoord(fout)

        assertEquals(503, antwoord.status)
        assertEquals(Foutcode.TIJDELIJK_NIET_BESCHIKBAAR.uri, (antwoord.entity as Problem).type)
        assertEquals(vooraf + 1, LogboekMeting.geweigerdTeller(meting).count())
    }

    private companion object {
        @JvmStatic
        fun logboekfouten() = listOf(LogboekWriteException("weg"), opslagfout())

        /** De constructor is privé: alleen de wrapper zelf maakt deze fout. */
        private fun opslagfout(): SpanStorageException =
            SpanStorageException::class.java.declaredConstructors.single { it.parameterCount == 4 }
                .apply { isAccessible = true }
                .newInstance("weg", null, null, null) as SpanStorageException
    }
}
