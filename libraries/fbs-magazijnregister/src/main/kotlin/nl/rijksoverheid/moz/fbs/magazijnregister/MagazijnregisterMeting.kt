package nl.rijksoverheid.moz.fbs.magazijnregister

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry

/**
 * Eén reeks met waarde 1 per ingeschreven magazijn, met OIN en naam als label. Hier en niet per dienst,
 * omdat de alertregel `MagazijnregistersVerschillen` de reeksen van de diensten op precies deze naam en
 * labels naast elkaar legt. Een functie en geen bean: niet elke consumer van deze library heeft een
 * registry.
 *
 * De inschrijvingen van dit moment; het register verandert alleen met een herstart. Het adres is geen
 * label: dat mag per dienst verschillen, bijvoorbeeld langs een eigen outway.
 */
fun Magazijnregister.registreerMeting(registry: MeterRegistry) {
    alle().forEach { inschrijving ->
        Gauge.builder("fbs.magazijnregister.magazijn") { 1.0 }
            .description("Ingeschreven magazijn in het register van deze dienst, altijd 1")
            .tag("oin", inschrijving.oin.waarde)
            .tag("naam", inschrijving.naam)
            .register(registry)
    }
}
