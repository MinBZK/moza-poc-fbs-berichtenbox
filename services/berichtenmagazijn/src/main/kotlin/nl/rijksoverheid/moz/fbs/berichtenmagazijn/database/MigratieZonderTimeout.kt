package nl.rijksoverheid.moz.fbs.berichtenmagazijn.database

import org.flywaydb.core.api.callback.Callback
import org.flywaydb.core.api.callback.Context
import org.flywaydb.core.api.callback.Event

/**
 * Laat een migratie zo lang duren als nodig. Flyway gebruikt de pool van de dienst, en daarop geldt
 * `network-timeout`: een migratie met een statement dat daar overheen gaat, zou bij elke start opnieuw afbreken.
 *
 * Terugzetten hoeft niet: Agroal geeft een connection bij teruggave weer de timeout van de pool.
 */
class MigratieZonderTimeout : Callback {

    override fun supports(event: Event, context: Context?): Boolean = event == Event.BEFORE_EACH_MIGRATE

    override fun canHandleInTransaction(event: Event, context: Context?): Boolean = true

    override fun handle(event: Event, context: Context) = context.connection.setNetworkTimeout(Runnable::run, 0)

    override fun getCallbackName(): String = "migratie-zonder-timeout"
}
