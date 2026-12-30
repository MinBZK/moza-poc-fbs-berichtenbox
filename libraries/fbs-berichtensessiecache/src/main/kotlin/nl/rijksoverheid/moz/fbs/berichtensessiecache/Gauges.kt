package nl.rijksoverheid.moz.fbs.berichtensessiecache

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.Metrics
import io.micrometer.core.instrument.Tags

/**
 * Registreert een gauge en haalt een eerdere met dezelfde naam en labels weg. De globale registry overleeft
 * een live reload; `register` geeft dan de oude gauge terug, die de vorige bean blijft lezen.
 */
internal fun vervangGauge(
    naam: String,
    uitleg: String,
    labels: Tags = Tags.empty(),
    eenheid: String? = null,
    waarde: () -> Double,
) {
    val registry = Metrics.globalRegistry

    registry.find(naam).tags(labels).gauge()?.let(registry::remove)

    Gauge.builder(naam) { waarde() }
        .description(uitleg)
        .tags(labels)
        .baseUnit(eenheid)
        .register(registry)
}
