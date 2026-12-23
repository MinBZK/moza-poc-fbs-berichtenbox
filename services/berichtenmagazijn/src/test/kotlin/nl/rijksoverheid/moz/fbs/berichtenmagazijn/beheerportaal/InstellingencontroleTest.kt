package nl.rijksoverheid.moz.fbs.berichtenmagazijn.beheerportaal

import io.mockk.every
import io.mockk.mockk
import io.quarkus.runtime.StartupEvent
import nl.rijksoverheid.moz.fbs.berichtenmagazijn.publicatie.DownstreamClient
import nl.rijksoverheid.moz.fbs.common.LdvEndpointValidator
import nl.rijksoverheid.moz.fbs.common.fsc.OutwayTlsValidator
import nl.rijksoverheid.moz.fbs.testhulp.Logvanger
import org.eclipse.microprofile.config.Config
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.util.Optional

class InstellingencontroleTest {

    private val lang = "x".repeat(32)

    private fun controle(
        profiel: String = "prod",
        logboekUrl: String = "jdbc:postgresql://db/ldv?sslmode=verify-full",
        outwayOpen: Boolean = false,
        bestemmingenOpen: Boolean = false,
        beheerpoortTls: String = "app",
        platform: String? = lang,
        extra: String? = null,
        portaal: String? = lang,
        volgend: String? = null,
    ): Instellingencontrole {
        val config = mockk<Config> { every { getOptionalValue(any(), String::class.java) } returns Optional.of("beheer") }
        val logboek = LdvEndpointValidator("postgresql", Optional.empty(), Optional.of(logboekUrl), profiel, true)
        val start = BeheerportaalStart(Optional.ofNullable(portaal), Optional.ofNullable(volgend), Optional.of(beheerpoortTls), profiel, config)

        logboek.onStartup(StartupEvent())
        start.controleer(StartupEvent())

        return Instellingencontrole(
            logboek,
            mockk<OutwayTlsValidator> { every { accepteertElkCertificaat() } returns outwayOpen },
            start,
            mockk<DownstreamClient> { every { controleertGeenBestemmingen() } returns bestemmingenOpen },
            Optional.ofNullable(platform),
            Optional.ofNullable(extra),
            profiel,
        )
    }

    @Test
    fun `een magazijn waar alles klopt, geeft geen melding`() {
        assertEquals(emptyList<Instellingmelding>(), controle().actief())
    }

    @Test
    fun `elke uitzondering geeft alleen haar eigen melding`() {
        val kort = "kort"

        assertEquals(listOf(Instellingmelding.LOGBOEK_ZONDER_TLS), controle(logboekUrl = "jdbc:postgresql://db/ldv").actief())
        assertEquals(listOf(Instellingmelding.OUTWAY_NIET_GECONTROLEERD), controle(outwayOpen = true).actief())
        assertEquals(listOf(Instellingmelding.BEHEERPOORT_ZONDER_TLS), controle(beheerpoortTls = "podnetwerk").actief())
        assertEquals(listOf(Instellingmelding.BESTEMMINGEN_NIET_GECONTROLEERD), controle(bestemmingenOpen = true).actief())
        assertEquals(listOf(Instellingmelding.MEETGEGEVENS_ZONDER_TOKEN), controle(platform = null).actief())
        assertEquals(listOf(Instellingmelding.EXTRA_TOKEN_TE_KORT), controle(extra = kort).actief())
        assertEquals(listOf(Instellingmelding.PORTAAL_TOKEN_TE_KORT), controle(portaal = kort, volgend = lang).actief())
        assertEquals(listOf(Instellingmelding.VOLGEND_TOKEN_TE_KORT), controle(volgend = kort).actief())
    }

    @ParameterizedTest
    @CsvSource("$LANG,false", "kort,true", ",true")
    fun `alleen een geldig extra token opent de meetgegevens zonder platformtoken`(extra: String?, dicht: Boolean) {
        val meldingen = controle(platform = null, extra = extra).actief()

        assertEquals(dicht, Instellingmelding.MEETGEGEVENS_ZONDER_TOKEN in meldingen)
        assertEquals(extra == "kort", Instellingmelding.EXTRA_TOKEN_TE_KORT in meldingen)
    }

    @Test
    fun `in dev gelden de eisen aan TLS en tokens niet`() {
        val meldingen = controle(profiel = "dev", logboekUrl = "jdbc:postgresql://db/ldv", beheerpoortTls = "podnetwerk", platform = null, portaal = "kort")

        assertEquals(emptyList<Instellingmelding>(), meldingen.actief())
    }

    // Wie de code opzoekt in de log of de handleiding, moet hem daar vinden.
    @Test
    fun `de code is het token dat de start ervoor logde`() {
        val (meldingen, log) = Logvanger().use { vanger ->
            controle(logboekUrl = "jdbc:postgresql://db/ldv", beheerpoortTls = "podnetwerk").actief() to vanger.tekst()
        }

        assertEquals(2, meldingen.size)
        assertEquals(emptyList<String>(), meldingen.map { it.code }.filterNot { "$it:" in log })
    }

    private companion object {
        const val LANG = "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
    }
}
