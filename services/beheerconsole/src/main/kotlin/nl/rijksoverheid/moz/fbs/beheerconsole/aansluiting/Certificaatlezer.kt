package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.time.Duration
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Waar een certificaat te lezen is. */
data class Tlsadres(val host: String, val poort: Int) {
    override fun toString(): String = "$host:$poort"
}

/**
 * Leest binnen [wachttijd] het certificaat dat een dienst bij het opzetten van TLS aanbiedt. Een sleutel is daar niet voor
 * nodig: ook een dienst die een clientcertificaat eist, zoals een inway, toont eerst zijn eigen.
 */
class Certificaatlezer(private val wachttijd: Duration) {

    /** @throws IOException als de dienst niet bereikbaar is of geen certificaat aanbiedt. */
    fun lees(adres: Tlsadres): X509Certificate {
        val vanger = Certificaatvanger()

        try {
            handshake(adres, vanger)
        } catch (e: IOException) {
            return vanger.certificaat ?: throw e
        }

        throw IOException("de handshake slaagde zonder certificaat")
    }

    private fun handshake(adres: Tlsadres, vanger: Certificaatvanger) {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(vanger), null) }

        Socket().use { kaal ->
            sluitNaWachttijd(kaal)
            kaal.connect(InetSocketAddress(adres.host, adres.poort), wachttijd.toMillis().toInt())

            (context.socketFactory.createSocket(kaal, adres.host, adres.poort, true) as SSLSocket).use {
                it.sslParameters = it.sslParameters.apply { serverNames = adres.sni() }
                it.startHandshake()
            }
        }
    }

    // Een time-out op het lezen telt per keer: een dienst die steeds één byte stuurt, houdt het scherm dan
    // eindeloos vast. Sluiten breekt het lezen af, hoe ver het ook is; op een gesloten socket doet het niets.
    private fun sluitNaWachttijd(verbinding: Socket) {
        Thread.startVirtualThread {
            Thread.sleep(wachttijd)
            verbinding.close()
        }
    }

    // Een router op SNI kiest hierop de dienst. Java stuurt uit zichzelf geen naam zonder punt mee, zoals
    // die van een dienst in hetzelfde cluster. Een IP-adres hoort niet in SNI.
    private fun Tlsadres.sni(): List<SNIHostName> = if (host.any(Char::isLetter)) listOf(SNIHostName(host)) else emptyList()

    /**
     * Onthoudt het certificaat en weigert het daarna altijd. Zo ontstaat er nooit een verbinding op grond
     * van een certificaat dat niemand controleerde: het lezen is hier het hele doel.
     */
    private class Certificaatvanger : X509TrustManager {
        var certificaat: X509Certificate? = null
            private set

        override fun checkServerTrusted(keten: Array<X509Certificate>, soort: String) {
            certificaat = keten.first()

            throw CertificateException("alleen gelezen, niet vertrouwd")
        }

        override fun checkClientTrusted(keten: Array<X509Certificate>, soort: String) =
            throw CertificateException("deze client accepteert geen verbindingen")

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
