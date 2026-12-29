package nl.rijksoverheid.moz.fbs.kern.exception

import java.io.IOException
import java.sql.SQLException
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Een fout zoals hij de applicatielog in mag: de types en de stack van de hele keten, zonder
 * messages.
 *
 * Een logger die een exceptie meekrijgt, drukt met de stacktrace ook de message af, en die
 * van elke cause en suppressed fout. Die messages zijn niet te vertrouwen: een database-driver
 * zet er het volledige `INSERT`-statement in, een HTTP-client een fragment van het antwoord,
 * en Jackson een stuk van de aangeboden JSON. Saneren door cijferreeksen weg te halen
 * volstaat niet, want dat laat vrije tekst ongemoeid.
 *
 * De stack blijft behouden, als throwable: log-pipelines die op het `thrown`-veld filteren
 * blijven werken. Waar het type de oorzaak niet onderscheidt, gaat een vaste code mee: de
 * SQLState van een [SQLException], de foutcode van Redis, en de alert waarmee de andere kant
 * een TLS-connection afbrak.
 *
 * Hoort bij de regels die stelsel en demo delen: ook de demo-diensten krijgen invoer met een
 * BSN, en hangen niet aan `fbs-common`.
 */
class Foutspoor private constructor(beschrijving: String, oorzaak: Foutspoor?) :
    RuntimeException(beschrijving, oorzaak, true, true) {

    companion object {
        /** Begrenst de kopie; een cyclische keten is zeldzaam maar mogelijk. */
        const val MAX_FOUTEN = 32

        private const val SQLSTATE_LENGTE = 5

        /** Op naam, net als [VERTX_FOUT]: deze library hangt niet aan de Redis-client. */
        private const val REDIS_FOUT = "io.vertx.redis.client.impl.types.ErrorType"

        /** Een gesloten lijst, want de rest van de melding citeert het commando. */
        private val REDIS_CODES = setOf(
            "ERR", "NOAUTH", "WRONGPASS", "NOPERM", "OOM", "READONLY", "LOADING", "MISCONF", "MASTERDOWN", "CLUSTERDOWN",
            "NOREPLICAS", "BUSY", "NOSCRIPT", "WRONGTYPE", "EXECABORT", "MOVED", "ASK", "TRYAGAIN", "CROSSSLOT",
            "CONNECTION_CLOSED",
        )

        /** Oorzaken die Redis en RediSearch zonder eigen code melden, of met het algemene `ERR`. */
        private val REDIS_ZINSDELEN = listOf(
            "no such index", "index already exists", "not loaded nor in schema", "unknown command", "invalid password",
            "max number of clients reached",
        )

        /** Heeft geen stack: zonder zijn melding zegt hij niets. */
        private const val VERTX_FOUT = "io.vertx.core.impl.NoStackTraceThrowable"

        private val VERTX_MELDINGEN = setOf("Redis waiting queue is full", "Connection is closed")

        // Bij TLS 1.3 verpakt de REST-client de alert als tekst in een kale IOException.
        private val TLS_ALERT = Regex("Received fatal alert: ([a-z_]{1,40})$")

        fun van(fout: Throwable): Foutspoor {
            // Een spoor van een spoor zou de types en codes vervangen door zijn eigen klassenaam.
            if (fout is Foutspoor) return fout

            // Op identiteit: equals van een vreemde exceptieklasse zegt hier niets.
            val gezien = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())

            return kopieer(fout, gezien) ?: Foutspoor(beschrijving(fout), null)
        }

        /** `null` voor een fout die al in het spoor zit of voorbij de grens valt. */
        private fun kopieer(fout: Throwable, gezien: MutableSet<Throwable>): Foutspoor? {
            if (gezien.size >= MAX_FOUTEN || !gezien.add(fout)) return null

            // De cause gaat via de constructor: een Throwable die met een lege cause is
            // gemaakt, weigert daarna initCause.
            val spoor = Foutspoor(beschrijving(fout), fout.cause?.let { kopieer(it, gezien) })
            spoor.stackTrace = fout.stackTrace
            fout.suppressed.forEach { onderdrukt -> kopieer(onderdrukt, gezien)?.let(spoor::addSuppressed) }

            return spoor
        }

        private fun beschrijving(fout: Throwable): String {
            if (fout is Foutspoor) return fout.message.orEmpty()

            val type = fout.javaClass.name

            val code = when {
                fout is SQLException -> sqlState(fout)
                fout is IOException -> fout.message?.let(TLS_ALERT::find)?.let { "TLS-alert=${it.groupValues[1]}" }
                type == REDIS_FOUT -> redisCode(fout.message.orEmpty())?.let { "Redis=$it" }
                type == VERTX_FOUT -> fout.message?.takeIf { it in VERTX_MELDINGEN }
                else -> null
            }

            return if (code == null) type else "$type ($code)"
        }

        /** Alleen een SQLState in de vaste vorm; de driver bepaalt wat erin staat. */
        private fun sqlState(fout: SQLException): String? =
            fout.sqlState?.takeIf { it.length == SQLSTATE_LENGTE && it.all(Char::isLetterOrDigit) }?.let { "SQLState=$it" }

        private fun redisCode(melding: String): String? =
            REDIS_ZINSDELEN.firstOrNull { melding.contains(it, ignoreCase = true) }
                ?: melding.substringBefore(' ').takeIf { it in REDIS_CODES }
    }
}
