package nl.rijksoverheid.moz.fbs.testhulp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.net.Socket
import java.net.SocketTimeoutException

class AfbrekendeServerTest {

    @Test
    fun `stuurt op elk verzoek alleen het begin en sluit dan`() {
        AfbrekendeServer("HTTP/1.1 200").use { server ->
            repeat(2) { verzoek(server).use { assertEquals("HTTP/1.1 200", it.getInputStream().readAllBytes().decodeToString()) } }
        }
    }

    @Test
    fun `een server die stilvalt stuurt het begin en houdt de connection open tot hij sluit`() {
        val server = AfbrekendeServer("half", valtStil = true)

        verzoek(server).use { connection ->
            assertEquals("half", connection.getInputStream().readNBytes(4).decodeToString())

            connection.soTimeout = 200

            assertThrows(SocketTimeoutException::class.java) { connection.getInputStream().read() }

            server.close()
            connection.soTimeout = 5000

            assertEquals(-1, connection.getInputStream().read())
        }
    }

    private fun verzoek(server: AfbrekendeServer) = Socket(server.url.host, server.url.port).apply {
        getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray())
    }
}
