package nl.rijksoverheid.moz.fbs.beheerconsole.portaal

import io.quarkus.runtime.StartupEvent
import nl.rijksoverheid.moz.fbs.beheerconsole.MagazijnportaalStart
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.StelselportaalStart
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

/**
 * Vangt wat de startbean van een portaal logt. De echte start is al voorbij als de test draait;
 * daarom roept de test de observer zelf nog eens aan.
 */
object Startmelding {
    fun van(meld: (StartupEvent) -> Unit): List<String> {
        val logger = Logger.getLogger(Portaal::class.java.name)
        val gevangen = mutableListOf<String>()

        val handler = object : Handler() {
            override fun publish(record: LogRecord) {
                gevangen += record.message
            }

            override fun flush() = Unit

            override fun close() = Unit
        }

        logger.addHandler(handler)

        try {
            meld(StartupEvent())
        } finally {
            logger.removeHandler(handler)
        }

        return gevangen
    }
}

/** De startbeans van beide portalen; een test zoekt hun observers op tussen alle startobservers. */
val PORTAALSTARTS = setOf(
    StelselportaalStart::class.java,
    MagazijnportaalStart::class.java,
)
