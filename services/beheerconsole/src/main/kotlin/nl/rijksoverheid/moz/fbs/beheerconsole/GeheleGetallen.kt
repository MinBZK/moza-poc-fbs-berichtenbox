package nl.rijksoverheid.moz.fbs.beheerconsole

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.cfg.CoercionAction
import com.fasterxml.jackson.databind.cfg.CoercionInputShape
import com.fasterxml.jackson.databind.type.LogicalType
import io.quarkus.jackson.ObjectMapperCustomizer
import jakarta.inject.Singleton

/**
 * Een geheel getal is in JSON een geheel getal. Jackson kapt een gebroken getal standaard af en leest ook tekst als
 * getal; een verzoek voor nummer 12.9 ging dan over nummer 12.
 */
@Singleton
class GeheleGetallen : ObjectMapperCustomizer {

    override fun customize(objectMapper: ObjectMapper) {
        objectMapper.coercionConfigFor(LogicalType.Integer)
            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
            .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
    }
}
