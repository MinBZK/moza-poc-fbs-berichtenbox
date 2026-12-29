package nl.rijksoverheid.moz.fbs.beheerconsole

import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import nl.rijksoverheid.moz.fbs.beheerconsole.aanleveren.AanleverclientOpties
import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.PrometheusclientOpties
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.StelselregisterclientOpties
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.ContractenclientOpties
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.MagazijnclientOpties

/**
 * Laat de start falen op een onbruikbare read-timeout. Zonder deze toets faalt pas de eerste klik op een scherm, met
 * een algemene fout die de instelling niet noemt.
 */
@ApplicationScoped
class Wachttijden {

    fun toets(@Observes start: StartupEvent) = toets()

    internal fun toets() = OPTIES.forEach { it.getContext(null) }

    private companion object {
        val OPTIES = listOf(
            StelselregisterclientOpties(),
            MagazijnclientOpties(),
            AanleverclientOpties(),
            ContractenclientOpties(),
            PrometheusclientOpties(),
        )
    }
}
