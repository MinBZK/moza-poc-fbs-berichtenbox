package nl.rijksoverheid.moz.fbs.testhulp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OngeldigeHttpTest {

    @Test
    fun `de fout lijkt uit de decoder van Netty te komen`() {
        assertEquals("io.netty.handler.codec.http.HttpObjectDecoder", ongeldigeHttp().stackTrace.first().className)
    }
}
