package nl.rijksoverheid.moz.fbs.beheerconsole.aansluiting

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.annotation.security.RolesAllowed
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.api.CertificatenApi
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Certificaat
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Certificatenlijst
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Link
import nl.rijksoverheid.moz.fbs.beheerconsole.api.model.Links
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.Stelseldocumentbron
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.Stelseldocumentlezer
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.Rol
import nl.rijksoverheid.moz.fbs.common.exception.FbsFoutException
import org.jboss.logging.Logger
import java.io.IOException
import java.net.URI
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Wanneer de certificaten van het eigen magazijn verlopen: dat van het adres in het stelseldocument, en
 * die van de adressen in de instellingen. Een adres dat niet te lezen is, krijgt een eigen regel met de
 * reden, zodat het de andere niet verbergt.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@RolesAllowed(Rol.MEEKIJKER)
class CertificatenResource(
    private val adressen: Certificaatadressen,
    private val bron: Stelseldocumentbron,
    private val magazijn: MagazijnRolvoorvoegsel,
    private val klok: Clock,
) : CertificatenApi {

    private val log = Logger.getLogger(CertificatenResource::class.java)

    private val lezer = Certificaatlezer(WACHTTIJD)

    override fun getCertificaten(): Certificatenlijst {
        val taken = listOf(Callable { publiek() }) + adressen.adressen.map { (naam, adres) -> Callable { lees(naam, adres) } }

        // Tegelijk, zodat een paar onbereikbare adressen samen niet langer duren dan één.
        val certificaten = Executors.newVirtualThreadPerTaskExecutor().use { it.invokeAll(taken) }.map { it.get() }

        return Certificatenlijst(certificaten, Links(Link("/api/v1/certificaten")))
    }

    /** Alleen uit een geldig document: een ander adres hoort het portaal niet te benaderen. */
    private fun publiek(): Certificaat {
        val gelezen = try {
            bron.haal()
        } catch (_: FbsFoutException) {
            return nietGelezen(PUBLIEK, null, "Het stelseldocument is niet opgehaald.")
        }

        if (gelezen.uitkomst != Stelseldocumentlezer.Uitkomst.Geldig) {
            return nietGelezen(PUBLIEK, null, "Het stelseldocument is niet geldig of niet getoetst, dus het adres is niet te vertrouwen.")
        }

        val url = gelezen.inhoud?.organisaties?.firstOrNull { it.oin == magazijn.oin }?.magazijnUrl
            ?: return nietGelezen(PUBLIEK, null, "Je magazijn staat niet in het stelseldocument.")

        val uri = runCatching { URI(url) }.getOrNull()

        return if (uri?.scheme.equals("https", ignoreCase = true) && uri?.host != null) {
            lees(PUBLIEK, Tlsadres(uri.host, if (uri.port == -1) HTTPS_POORT else uri.port))
        } else {
            nietGelezen(PUBLIEK, url, "Dit adres gebruikt geen https, en heeft dus geen certificaat.")
        }
    }

    private fun lees(naam: String, adres: Tlsadres): Certificaat = try {
        gelezen(naam, adres, lezer.lees(adres))
    } catch (e: IOException) {
        log.warnf("Certificaat van %s (%s) niet gelezen: %s", naam, adres, e.javaClass.simpleName)

        nietGelezen(naam, adres.toString(), "Het adres is niet bereikbaar, of biedt geen certificaat aan.")
    }

    private fun gelezen(naam: String, adres: Tlsadres, certificaat: X509Certificate): Certificaat {
        val vanaf = certificaat.notBefore.toInstant()
        val tot = certificaat.notAfter.toInstant()

        return Certificaat(naam, status(vanaf, tot, klok.instant()))
            .adres(adres.toString())
            .geldigVanaf(vanaf)
            .geldigTot(tot)
    }

    private fun nietGelezen(naam: String, adres: String?, reden: String) =
        Certificaat(naam, Certificaat.StatusEnum.NIET_GELEZEN).adres(adres).reden(reden)

    internal companion object {
        const val PUBLIEK = "Adres in het stelseldocument"

        private const val HTTPS_POORT = 443

        private val WACHTTIJD: Duration = Duration.ofSeconds(3)

        // Korter dan de 30 dagen waarop automatische vernieuwing gewoonlijk begint: wie dat heeft
        // ingericht, ziet de waarschuwing pas als het vernieuwen niet lukt.
        private val BINNENKORT: Duration = Duration.ofDays(28)

        fun status(vanaf: Instant, tot: Instant, nu: Instant): Certificaat.StatusEnum = when {
            nu.isAfter(tot) -> Certificaat.StatusEnum.VERLOPEN
            nu.isBefore(vanaf) -> Certificaat.StatusEnum.NOG_NIET_GELDIG
            nu.isAfter(tot.minus(BINNENKORT)) -> Certificaat.StatusEnum.VERLOOPT_BINNENKORT
            else -> Certificaat.StatusEnum.GELDIG
        }
    }
}
