package nl.rijksoverheid.moz.fbs.common.exception

import io.netty.handler.codec.PrematureChannelClosureException
import io.netty.handler.codec.http.HttpObjectDecoder
import io.vertx.core.http.HttpClosedException

/**
 * Wat er mis was met een HTTP-antwoord dat niet compleet of niet geldig was, als vervolg op de naam van de bron, of
 * `null` als [fout] iets anders is. De REST-client geeft deze fouten kaal door, zonder `ProcessingException` eromheen,
 * omdat het geen `IOException`s zijn.
 *
 * - De connection sloot tijdens de body ([HttpClosedException], ook als onze eigen grens op stilstand hem sloot) of
 *   tijdens de headers ([PrematureChannelClosureException]).
 * - Het antwoord was geen geldige HTTP. Netty gooit daarvoor een gewone [IllegalArgumentException]; alleen aan de
 *   decoder in de stacktrace is te zien dat het geen eigen fout is.
 */
fun duidKapotAntwoord(fout: Throwable): String? = when {
    fout is HttpClosedException || fout is PrematureChannelClosureException -> "verbrak de verbinding vóór het einde van zijn antwoord"
    fout is IllegalArgumentException && fout.stackTrace.any { it.className == DECODER } -> "stuurde geen geldige HTTP"
    else -> null
}

fun isKapotAntwoord(fout: Throwable): Boolean = duidKapotAntwoord(fout) != null

private val DECODER = HttpObjectDecoder::class.java.name
