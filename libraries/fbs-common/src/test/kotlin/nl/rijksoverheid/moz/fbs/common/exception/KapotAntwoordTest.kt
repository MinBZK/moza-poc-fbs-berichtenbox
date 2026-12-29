package nl.rijksoverheid.moz.fbs.common.exception

import io.netty.buffer.Unpooled
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.DecoderException
import io.netty.handler.codec.DecoderResultProvider
import io.netty.handler.codec.PrematureChannelClosureException
import io.netty.handler.codec.http.DefaultHttpHeaders
import io.netty.handler.codec.http.HttpClientCodec
import io.vertx.core.http.HttpClosedException
import javax.net.ssl.SSLException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class KapotAntwoordTest {

    @Test
    fun `een connection die te vroeg sluit is een afgebroken antwoord`() {
        listOf(HttpClosedException("x"), PrematureChannelClosureException("x")).forEach { fout ->
            assertEquals("verbrak de verbinding vóór het einde van zijn antwoord", duidKapotAntwoord(fout))
        }
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "onzin\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\n{}XX\r\n",
        ],
    )
    fun `een fout uit de decoder is ongeldige HTTP`(antwoord: String) {
        val decoder = EmbeddedChannel(HttpClientCodec())
        decoder.writeInbound(Unpooled.copiedBuffer(antwoord, Charsets.US_ASCII))

        val fout = generateSequence { decoder.readInbound<DecoderResultProvider>() }
            .map { it.decoderResult() }
            .first { it.isFailure }
            .cause()

        assertEquals("stuurde geen geldige HTTP", duidKapotAntwoord(fout), "$fout")
    }

    @Test
    fun `een fout uit de TLS-laag is geen eigen fout`() {
        assertEquals("stuurde een antwoord dat op de TLS-laag niet te lezen was", duidKapotAntwoord(DecoderException(SSLException("x"))))
    }

    @Test
    fun `een eigen fout is geen kapot antwoord, ook niet als Netty hem gooit`() {
        val eigenHeader = assertThrows<IllegalArgumentException> { DefaultHttpHeaders().add("X-Test", "a\r\nb") }

        val gesloten = IllegalStateException("Client is closed").apply {
            stackTrace = arrayOf(StackTraceElement("io.vertx.core.http.impl.Http1xClientConnection", "createStream", null, -1))
        }

        listOf(eigenHeader, gesloten, IllegalArgumentException("x"), NumberFormatException("x"), IllegalStateException("x"), DecoderException("x"), DecoderException(IllegalStateException("x"))).forEach { fout ->
            assertNull(duidKapotAntwoord(fout), "$fout")
            assertFalse(isKapotAntwoord(fout), "$fout")
        }
    }
}
