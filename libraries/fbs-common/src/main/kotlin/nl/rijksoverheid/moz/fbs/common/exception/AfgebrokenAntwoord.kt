package nl.rijksoverheid.moz.fbs.common.exception

import io.netty.handler.codec.PrematureChannelClosureException
import io.vertx.core.http.HttpClosedException

/**
 * Of de andere kant de connection sloot voordat zijn antwoord compleet was: tijdens de body
 * ([HttpClosedException]) of tijdens de headers ([PrematureChannelClosureException]). De REST-client
 * geeft allebei kaal door, zonder `ProcessingException` eromheen, omdat het geen `IOException`s zijn.
 */
fun isAfgebrokenAntwoord(fout: Throwable): Boolean =
    fout is HttpClosedException || fout is PrematureChannelClosureException
