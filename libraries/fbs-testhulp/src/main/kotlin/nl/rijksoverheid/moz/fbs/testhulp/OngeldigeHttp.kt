package nl.rijksoverheid.moz.fbs.testhulp

/**
 * Een fout zoals Netty die geeft bij een antwoord dat geen geldige HTTP is: een gewone exceptie, alleen te herkennen
 * aan de decoder in haar stacktrace. Nagebouwd, omdat deze module geen Netty kent; de toets tegen de echte decoder
 * staat bij de herkenning zelf.
 */
fun ongeldigeHttp(): RuntimeException = IllegalArgumentException("invalid version format").apply {
    stackTrace = arrayOf(StackTraceElement("io.netty.handler.codec.http.HttpObjectDecoder", "decode", null, -1))
}
