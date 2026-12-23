package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.Testketen
import java.io.IOException
import java.net.InetAddress
import java.security.KeyStore
import java.util.concurrent.LinkedBlockingQueue
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SNIHostName
import javax.net.ssl.SNIServerName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.StandardConstants
import kotlin.concurrent.thread

/** Een dienst op localhost die het certificaat van [keten] aanbiedt, desgewenst alleen met mTLS zoals een inway. */
class Tlsdienst(keten: Testketen, eistClientcertificaat: Boolean = false, protocol: String = "TLSv1.3") : AutoCloseable {

    /** De hostnamen die clients via SNI meestuurden. */
    val gevraagd = LinkedBlockingQueue<String>()

    /** Wat er na het opzetten van TLS binnenkwam; leeg zolang niemand een verbinding opbouwt. */
    val geslaagd = LinkedBlockingQueue<Boolean>()

    private val server: SSLServerSocket

    init {
        val wachtwoord = "test".toCharArray()
        val opslag = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("leaf", keten.sleutel, wachtwoord, arrayOf(keten.certificaat, keten.root))
        }
        val sleutels = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(opslag, wachtwoord) }
        val context = SSLContext.getInstance("TLS").apply { init(sleutels.keyManagers, null, null) }

        server = context.serverSocketFactory.createServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress()) as SSLServerSocket
        server.needClientAuth = eistClientcertificaat
        server.enabledProtocols = arrayOf(protocol)

        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching { (server.accept() as SSLSocket).use(::bedien) }
            }
        }
    }

    val adres get() = Tlsadres("localhost", server.localPort)

    private fun bedien(verbinding: SSLSocket) {
        verbinding.soTimeout = WACHTTIJD
        verbinding.sslParameters = verbinding.sslParameters.apply { sniMatchers = listOf(Onthouder()) }

        try {
            verbinding.startHandshake()
            geslaagd += true
        } catch (_: IOException) {
            // De lezer breekt de handshake altijd af.
        }
    }

    private inner class Onthouder : javax.net.ssl.SNIMatcher(StandardConstants.SNI_HOST_NAME) {
        override fun matches(naam: SNIServerName): Boolean = gevraagd.add(SNIHostName(naam.encoded).asciiName)
    }

    override fun close() = server.close()

    private companion object {
        const val BACKLOG = 10
        const val WACHTTIJD = 5000
    }
}
