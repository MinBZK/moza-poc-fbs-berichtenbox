package nl.rijksoverheid.moz.fbs.common

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class StilstandgrensTest {

    @ParameterizedTest
    @ValueSource(longs = [1, 10_000, Int.MAX_VALUE / 2L])
    fun `de grens is twee keer de read-timeout`(readTimeout: Long) {
        assertEquals(2 * readTimeout, stilstandgrens(readTimeout, "x.read-timeout").toLong())
    }

    @ParameterizedTest
    @ValueSource(longs = [Long.MIN_VALUE, -1, 0, Int.MAX_VALUE / 2L + 1, Long.MAX_VALUE])
    fun `een read-timeout zonder bruikbare grens wordt geweigerd, met de instelling erbij`(readTimeout: Long) {
        val fout = assertThrows<IllegalArgumentException> { stilstandgrens(readTimeout, "x.read-timeout") }

        assertTrue("x.read-timeout" in fout.message!! && "$readTimeout" in fout.message!!, fout.message)
    }
}
