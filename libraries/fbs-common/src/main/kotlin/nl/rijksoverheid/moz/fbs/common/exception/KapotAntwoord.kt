package nl.rijksoverheid.moz.fbs.common.exception

import io.netty.handler.codec.DecoderException
import io.netty.handler.codec.PrematureChannelClosureException
import io.netty.handler.codec.http.HttpObjectDecoder
import io.vertx.core.http.HttpClosedException
import javax.net.ssl.SSLException

/**
 * Wat er mis was met een HTTP-antwoord dat niet compleet of niet geldig was, als vervolg op de naam van de bron, of
 * `null` als [fout] iets anders is. De REST-client geeft deze fouten kaal door, zonder `ProcessingException` eromheen,
 * omdat het geen `IOException`s zijn.
 *
 * - De connection sloot tijdens de body ([HttpClosedException], ook als onze eigen grens op stilstand hem sloot) of
 *   tijdens de headers ([PrematureChannelClosureException]).
 * - De TLS-laag kon het antwoord niet lezen: een [DecoderException] met een [SSLException] als cause.
 * - Het antwoord was geen geldige HTTP. Netty gooit daarvoor een [DecoderException] of een gewone
 *   [IllegalArgumentException], en Vert.x bij een onbekende HTTP-versie een [IllegalStateException]; alleen aan de
 *   stacktrace is te zien dat het geen eigen fout is.
 */
fun duidKapotAntwoord(fout: Throwable): String? = when {
    fout is HttpClosedException || fout is PrematureChannelClosureException -> "verbrak de verbinding vóór het einde van zijn antwoord"
    fout is DecoderException && fout.cause is SSLException -> "stuurde een antwoord dat op de TLS-laag niet te lezen was"
    isDecoderfout(fout) || isOnbekendeHttpVersie(fout) -> "stuurde geen geldige HTTP"
    else -> null
}

fun isKapotAntwoord(fout: Throwable): Boolean = duidKapotAntwoord(fout) != null

private fun isDecoderfout(fout: Throwable): Boolean =
    (fout is IllegalArgumentException || fout is DecoderException) && fout.stackTrace.any { it.className == DECODER }

private fun isOnbekendeHttpVersie(fout: Throwable): Boolean =
    fout is IllegalStateException &&
        fout.stackTrace.firstOrNull()?.let { it.className == VERTX_CLIENT && it.methodName == "validateMessage" } == true

private val DECODER = HttpObjectDecoder::class.java.name

/** Een interne klasse van Vert.x, vandaar als tekst. */
private const val VERTX_CLIENT = "io.vertx.core.http.impl.Http1xClientConnection"
