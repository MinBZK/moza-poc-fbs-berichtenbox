package nl.rijksoverheid.moz.fbs.beheerconsole.stelsel

import io.smallrye.config.ConfigMapping
import io.smallrye.config.WithDefault
import io.smallrye.config.WithName
import java.util.Optional

/**
 * Wat een afnemer vooraf vastlegt om het stelseldocument te kunnen verifiëren. De uitgever en de
 * omgeving zijn verplicht zodra er een stelselregister is; dat controleert [StelselregisterAdres].
 */
@ConfigMapping(prefix = "beheerconsole.stelseldocument")
interface StelseldocumentConfig {

    /**
     * De root van de stelselbeheerder als PEM. In dev en test mag hij ontbreken: dan meldt het
     * overzicht `NIET_GETOETST`. Daarbuiten weigert de start zonder root, tenzij [unsafeZonderRoot].
     */
    fun root(): Optional<String>

    /** De OIN van de stelselbeheerder: `iss` en het `serialNumber` van het ondertekencertificaat. */
    fun uitgever(): Optional<String>

    /** De omgeving waarvoor deze console het document accepteert (`environment`). */
    fun omgeving(): Optional<String>

    /** Buiten dev en test zonder root starten; alleen bewust, zie `StelselregisterAdres`. */
    @WithName("unsafe-zonder-root")
    @WithDefault("false")
    fun unsafeZonderRoot(): Boolean
}
