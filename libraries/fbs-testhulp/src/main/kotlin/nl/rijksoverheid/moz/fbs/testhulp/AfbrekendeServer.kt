package nl.rijksoverheid.moz.fbs.testhulp

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Stuurt op elk verzoek alleen [begin] en sluit dan de connection, of houdt hem met [valtStil] open
 * zonder nog iets te sturen. WireMock kan niet midden in de headers stoppen, en ook niet na een half
 * antwoord stilvallen.
 */
class AfbrekendeServer(private val begin: String, private val valtStil: Boolean = false) : AutoCloseable {

    private val socket = ServerSocket(0, WACHTRIJ, InetAddress.getLoopbackAddress())
    private val gesloten = CountDownLatch(1)
    private val connections = ConcurrentHashMap.newKeySet<Socket>()

    val url: URI = URI("http://${socket.inetAddress.hostAddress}:${socket.localPort}")

    init {
        thread(isDaemon = true) {
            // close() laat accept() falen; dat is het einde van deze thread.
            runCatching {
                while (true) {
                    val connection = socket.accept()
                    connections.add(connection)

                    // Een connection die close() of de client onder het lezen sluit, geeft een IOException.
                    thread(isDaemon = true) { runCatching { connection.use(::antwoord) } }
                }
            }
        }
    }

    private fun antwoord(connection: Socket) {
        // Eerst de headers van het verzoek lezen: ongelezen bytes maken van het sluiten een reset.
        val verzoek = connection.getInputStream().bufferedReader()

        do {
            val regel = verzoek.readLine()
        } while (!regel.isNullOrEmpty())

        connection.getOutputStream().write(begin.toByteArray())

        if (valtStil) gesloten.await()
    }

    override fun close() {
        gesloten.countDown()
        socket.close()
        connections.forEach(Socket::close)
    }

    private companion object {
        const val WACHTRIJ = 5
    }
}
