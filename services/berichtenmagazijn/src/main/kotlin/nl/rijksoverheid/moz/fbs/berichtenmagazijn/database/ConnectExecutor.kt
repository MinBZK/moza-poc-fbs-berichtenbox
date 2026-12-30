package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import java.util.concurrent.Executor

/**
 * Opent voor de driver een connection; de driver maakt hem zelf aan, uit de property `connectExecutor`.
 *
 * Bij `loginTimeout` breekt de driver een poging af met een interrupt. Alleen op een virtual thread sluit
 * die ook de socket; op een gewone thread blijft elke afgebroken poging hangen, met haar thread en socket.
 */
class ConnectExecutor : Executor {

    override fun execute(taak: Runnable) {
        Thread.ofVirtual().name("database-connect").start(taak)
    }
}
