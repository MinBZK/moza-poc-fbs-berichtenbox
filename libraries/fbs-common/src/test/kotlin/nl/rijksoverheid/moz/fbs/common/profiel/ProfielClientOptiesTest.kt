package nl.rijksoverheid.moz.fbs.common.profiel

import io.vertx.core.http.HttpClientOptions
import nl.rijksoverheid.moz.fbs.common.StilstandClientOpties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.util.concurrent.TimeUnit

class ProfielClientOptiesTest {

    // Bij gelijke grenzen kan een trage dienst als verbroken connection tellen: de meting zegt dan netwerkfout.
    @ParameterizedTest
    @ValueSource(longs = [500, 5_000, 30_000])
    fun `een stille connection sluit pas na de read-timeout`(readTimeout: Long) {
        val opties = object : StilstandClientOpties("x.read-timeout", { readTimeout }) {}.getContext(HttpClientOptions::class.java)

        assertEquals(TimeUnit.MILLISECONDS, opties.idleTimeoutUnit)
        assertEquals(2 * readTimeout, opties.idleTimeout.toLong())
    }

    @Test
    fun `zonder ingestelde read-timeout geldt die van Quarkus`() {
        assertEquals(60_000, ProfielClientOpties().getContext(HttpClientOptions::class.java).idleTimeout)
    }
}
