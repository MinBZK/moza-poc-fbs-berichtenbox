package nl.rijksoverheid.moz.fbs.common.profiel

import io.vertx.core.http.HttpClientOptions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.concurrent.TimeUnit

class ProfielClientOptiesTest {

    // Gelijk aan de read-timeout zou een trage dienst als verbroken connection tellen, en dan volgt er geen retry.
    @ParameterizedTest
    @ValueSource(longs = [500, 5_000, 30_000])
    fun `een stille connection sluit pas na de read-timeout`(readTimeout: Long) {
        val opties = ProfielClientOpties { readTimeout }.getContext(HttpClientOptions::class.java)

        assertEquals(TimeUnit.MILLISECONDS, opties.idleTimeoutUnit)
        assertEquals(2 * readTimeout, opties.idleTimeout.toLong())
    }
}
