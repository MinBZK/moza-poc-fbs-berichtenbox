package nl.rijksoverheid.moz.fbs.berichtensessiecache.berichten

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import kotlin.concurrent.thread

/** Stuurt op elk verzoek alleen [begin] en sluit dan. WireMock kan niet midden in de headers stoppen. */
internal class AfbrekendeServer(private val begin: String) : AutoCloseable {

    private val socket = ServerSocket(0, 5, InetAddress.getLoopbackAddress())

    val url: URI = URI("http://${socket.inetAddress.hostAddress}:${socket.localPort}")

    init {
        thread(isDaemon = true) {
            // close() laat accept() falen; dat is het einde van deze thread.
            runCatching { while (true) socket.accept().use(::breekAf) }
        }
    }

    private fun breekAf(verbinding: Socket) {
        // Eerst het hele verzoek lezen: ongelezen bytes maken van het sluiten een reset.
        val verzoek = verbinding.getInputStream().bufferedReader()

        do {
            val regel = verzoek.readLine()
        } while (!regel.isNullOrEmpty())

        verbinding.getOutputStream().write(begin.toByteArray())
    }

    override fun close() = socket.close()
}
