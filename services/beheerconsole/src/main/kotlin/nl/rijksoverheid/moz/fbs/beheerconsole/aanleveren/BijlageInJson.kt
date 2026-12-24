package nl.rijksoverheid.moz.fbs.beheerconsole.aanleveren

import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.arc.properties.IfBuildProperty
import io.quarkus.jackson.ObjectMapperCustomizer
import jakarta.inject.Singleton
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal

/**
 * Een bijlage staat als Base64 in één JSON-tekst. Jackson weigert standaard een tekst boven 20 miljoen tekens, dus
 * al een bijlage van 15 MB. De echte grens is de maximale grootte van het verzoek (40 MiB); die geldt al vóór het
 * lezen van de JSON, en deze is er gelijk aan.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@Singleton
class BijlageInJson : ObjectMapperCustomizer {

    override fun customize(objectMapper: ObjectMapper) {
        val grenzen = objectMapper.factory.streamReadConstraints().rebuild().maxStringLength(MAX_TEKENS).build()

        objectMapper.factory.setStreamReadConstraints(grenzen)
    }

    private companion object {
        const val MAX_TEKENS = 40 * 1024 * 1024
    }
}
