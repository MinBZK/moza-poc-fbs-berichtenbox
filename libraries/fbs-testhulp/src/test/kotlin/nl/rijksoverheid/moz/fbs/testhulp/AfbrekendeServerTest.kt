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
        AfbrekendeServer("half", valtStil = true).use { server ->
            verzoek(server).use { connection ->
                assertEquals("half", connection.getInputStream().readNBytes(4).decodeToString())

                connection.soTimeout = 200

                assertThrows(SocketTimeoutException::class.java) { connection.getInputStream().read() }

                server.close()
                connection.soTimeout = RUIM_MS

                assertEquals(-1, connection.getInputStream().read())
            }
        }
    }

    @Test
    fun `sluiten laat ook een connection los waarover nooit een verzoek kwam`() {
        AfbrekendeServer("half").use { server ->
            verbind(server).use { zonderVerzoek ->
                // Dit antwoord bewijst dat de eerdere connection al geaccepteerd is.
                verzoek(server).use { it.getInputStream().readAllBytes() }

                server.close()

                assertEquals(-1, zonderVerzoek.getInputStream().read())
            }
        }
    }

    private fun verbind(server: AfbrekendeServer) = Socket(server.url.host, server.url.port).apply { soTimeout = RUIM_MS }

    private fun verzoek(server: AfbrekendeServer) = verbind(server).apply {
        getOutputStream().write("GET / HTTP/1.1\r\n\r\n".toByteArray())
    }

    private companion object {
        const val RUIM_MS = 5000
    }
}
