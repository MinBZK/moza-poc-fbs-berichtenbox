package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.Testketen
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class CertificaatlezerTest {

    private val lezer = Certificaatlezer(Duration.ofMillis(500))

    @ParameterizedTest
    @CsvSource("false,TLSv1.3", "true,TLSv1.3", "false,TLSv1.2", "true,TLSv1.2")
    fun `het eigen certificaat van de dienst komt terug, ook als die mTLS eist`(mtls: Boolean, protocol: String) {
        Tlsdienst(Testketen.geldig, mtls, protocol).use { dienst ->
            assertEquals(Testketen.geldig.certificaat, lezer.lees(dienst.adres))
            assertEquals("localhost", dienst.gevraagd.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `een IP-adres gaat niet mee als naam`() {
        Tlsdienst(Testketen.geldig).use { dienst ->
            assertEquals(Testketen.geldig.certificaat, lezer.lees(dienst.adres.copy(host = "127.0.0.1")))
            assertEquals(null, dienst.gevraagd.poll(200, TimeUnit.MILLISECONDS))
        }
    }

    // De keten is van een onbekende root: er mag nooit een verbinding ontstaan waar iets overheen kan.
    @Test
    fun `er ontstaat geen verbinding`() {
        Tlsdienst(Testketen.geldig).use { dienst ->
            lezer.lees(dienst.adres)

            assertEquals(null, dienst.geslaagd.poll(500, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun `een dienst die niet luistert, geeft een fout`() {
        val vrij = ServerSocket(0).use { it.localPort }

        assertThrows<IOException> { lezer.lees(Tlsadres("localhost", vrij)) }
        assertThrows<IOException> { lezer.lees(Tlsadres("bestaat-niet.invalid", 443)) }
    }

    @Test
    fun `een dienst zonder TLS geeft een fout`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) { server.accept().use { it.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()) } }

            assertThrows<IOException> { lezer.lees(Tlsadres("localhost", server.localPort)) }
        }
    }

    @Test
    fun `een dienst die druppelsgewijs antwoordt, houdt het scherm niet vast`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    server.accept().use { verbinding ->
                        // De kop van een TLS-record van 16 KiB, en daarna steeds één byte.
                        verbinding.getOutputStream().write(byteArrayOf(22, 3, 3, 64, 0))

                        while (true) {
                            verbinding.getOutputStream().write(0)
                            Thread.sleep(100)
                        }
                    }
                }
            }

            assertTimeoutPreemptively(Duration.ofSeconds(5)) {
                assertThrows<IOException> { lezer.lees(Tlsadres("localhost", server.localPort)) }
            }
        }
    }

    @Test
    fun `een dienst die niets zegt, houdt het scherm niet vast`() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            assertTimeoutPreemptively(Duration.ofSeconds(5)) {
                assertThrows<IOException> { lezer.lees(Tlsadres("localhost", server.localPort)) }
            }
        }
    }
}
