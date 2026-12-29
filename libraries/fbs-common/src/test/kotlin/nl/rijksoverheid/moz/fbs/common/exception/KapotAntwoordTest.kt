package nl.rijksoverheid.moz.fbs.common.exception

import io.netty.buffer.Unpooled
import io.netty.channel.embedded.EmbeddedChannel
import io.netty.handler.codec.PrematureChannelClosureException
import io.netty.handler.codec.http.DefaultHttpHeaders
import io.netty.handler.codec.http.HttpClientCodec
import io.vertx.core.http.HttpClosedException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class KapotAntwoordTest {

    @Test
    fun `een connection die te vroeg sluit is een afgebroken antwoord`() {
        listOf(HttpClosedException("x"), PrematureChannelClosureException("x")).forEach { fout ->
            assertEquals("verbrak de verbinding vóór het einde van zijn antwoord", duidKapotAntwoord(fout))
        }
    }

    @Test
    fun `een fout uit de decoder is ongeldige HTTP`() {
        val decoder = EmbeddedChannel(HttpClientCodec())
        decoder.writeInbound(Unpooled.copiedBuffer("onzin\r\n\r\n", Charsets.US_ASCII))
        val antwoord = decoder.readInbound<io.netty.handler.codec.http.HttpObject>()
        val fout = (antwoord as io.netty.handler.codec.DecoderResultProvider).decoderResult().cause()

        assertEquals("stuurde geen geldige HTTP", duidKapotAntwoord(fout))
    }

    @Test
    fun `een eigen fout is geen kapot antwoord, ook niet als Netty hem gooit`() {
        val eigenHeader = assertThrows<IllegalArgumentException> { DefaultHttpHeaders().add("X-Test", "a\r\nb") }

        listOf(eigenHeader, IllegalArgumentException("x"), NumberFormatException("x"), IllegalStateException("x")).forEach { fout ->
            assertNull(duidKapotAntwoord(fout), "$fout")
            assertFalse(isKapotAntwoord(fout), "$fout")
        }
    }
}
