package nl.rijksoverheid.moz.fbs.berichtenmagazijn.retention

import java.time.Period
import java.time.format.DateTimeParseException

/** De termijn uit [waarde]. Is die ongeldig, dan noemt de fout de [instelling] die de operator moet herstellen. */
internal fun bewaartermijn(instelling: String, waarde: String): Period {
    val termijn = try {
        Period.parse(waarde)
    } catch (e: DateTimeParseException) {
        throw IllegalArgumentException("$instelling is geen geldige periode, zoals P1Y: '$waarde'", e)
    }

    require(!termijn.isZero && !termijn.isNegative) { "$instelling moet langer zijn dan nul: anders verdwijnt alles meteen" }

    return termijn
}
