package nl.rijksoverheid.moz.fbs.berichtenmagazijn

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * De tests met het profiel buiten dev en test draaien alleen in het stelselregister. Ze zeggen iets over
 * dit magazijn zolang de kopieën van `BeheerpoortBeveiliging` gelijk zijn.
 */
class BeheerpoortBeveiligingKopieTest {

    private fun bron(dienst: String): String =
        Path.of("..", dienst, "src/main/kotlin/nl/rijksoverheid/moz/fbs", dienst, "BeheerpoortBeveiliging.kt").readText()
            .removePrefix("package nl.rijksoverheid.moz.fbs.$dienst\n")

    @ParameterizedTest
    @ValueSource(strings = ["berichtenuitvraag", "stelselregister"])
    fun `de kopie is gelijk aan die van het magazijn`(dienst: String) {
        assertEquals(bron("berichtenmagazijn"), bron(dienst))
    }
}
