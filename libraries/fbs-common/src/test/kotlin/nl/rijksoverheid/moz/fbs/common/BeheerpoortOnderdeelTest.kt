package nl.rijksoverheid.moz.fbs.common

import nl.rijksoverheid.moz.fbs.common.BeheerpoortToegang.Onderdeel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class BeheerpoortOnderdeelTest {

    @ParameterizedTest
    @ValueSource(strings = ["/q/metrics", "/q/metrics/", "/q/metrics/prometheus"])
    fun `de meetgegevens en wat eronder hangt`(pad: String) {
        assertEquals(Onderdeel.MEETGEGEVENS, BeheerpoortToegang.onderdeel(pad, "/q"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/q/beheerportaal", "/q/beheerportaal/v1/aanmeldingen"])
    fun `de beheerportaal-API en wat eronder hangt`(pad: String) {
        assertEquals(Onderdeel.BEHEERPORTAAL, BeheerpoortToegang.onderdeel(pad, "/q"))
    }

    // De segmentgrens telt: een pad dat toevallig zo begint, krijgt het token van dat onderdeel niet.
    @ParameterizedTest
    @ValueSource(strings = ["", "/", "/q", "/q/", "/q/metricsx", "/q/beheerportaalx/v1", "/metrics", "/qq/metrics", "/q/health"])
    fun `elk ander pad hoort bij geen onderdeel`(pad: String) {
        assertNull(BeheerpoortToegang.onderdeel(pad, "/q"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/beheer", "beheer", "beheer/", "/beheer/"])
    fun `de root is instelbaar, met of zonder schuine strepen`(root: String) {
        assertEquals(Onderdeel.MEETGEGEVENS, BeheerpoortToegang.onderdeel("/beheer/metrics", root))
        assertNull(BeheerpoortToegang.onderdeel("/q/metrics", root))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "/"])
    fun `een lege root zet de onderdelen op het hoogste niveau`(root: String) {
        assertEquals(Onderdeel.BEHEERPORTAAL, BeheerpoortToegang.onderdeel("/beheerportaal/v1/x", root))
        assertNull(BeheerpoortToegang.onderdeel("/", root))
    }
}
