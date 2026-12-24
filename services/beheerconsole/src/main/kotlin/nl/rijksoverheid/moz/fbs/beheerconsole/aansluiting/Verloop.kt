package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import java.time.Duration
import java.time.Instant

// Korter dan de 30 dagen waarop automatische vernieuwing gewoonlijk begint: wie dat heeft ingericht, ziet
// de waarschuwing pas als het vernieuwen niet lukt.
private val BINNENKORT: Duration = Duration.ofDays(28)

/** Eindigt [tot] binnen 28 dagen na [nu]? */
internal fun verlooptBinnenkort(tot: Instant, nu: Instant): Boolean = nu.isAfter(tot.minus(BINNENKORT))
