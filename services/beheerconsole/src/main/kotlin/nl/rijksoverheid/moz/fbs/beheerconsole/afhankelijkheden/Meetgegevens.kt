package nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden

import io.quarkus.arc.properties.IfBuildProperty
import jakarta.enterprise.context.ApplicationScoped
import nl.rijksoverheid.moz.fbs.beheerconsole.Portaal
import nl.rijksoverheid.moz.fbs.beheerconsole.toegang.MagazijnRolvoorvoegsel
import nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij.Bronlezer
import nl.rijksoverheid.moz.fbs.common.FoutBeschrijving
import org.eclipse.microprofile.rest.client.inject.RestClient
import org.jboss.logging.Logger

/**
 * Stelt één vraag aan Prometheus en eist een volledig antwoord. De OIN in [selectie] is een filter en geen
 * afscherming: wie bij die Prometheus kan, ziet elk magazijn.
 */
@IfBuildProperty(name = Portaal.SLEUTEL, stringValue = Portaal.MAGAZIJN)
@ApplicationScoped
class Meetgegevens(
    @param:RestClient private val prometheus: PrometheusClient,
    private val verbinding: Monitoringverbinding,
    private val magazijn: MagazijnRolvoorvoegsel,
) {

    private val log = Logger.getLogger(Meetgegevens::class.java)

    /** Kiest in een vraag de reeksen van het eigen magazijn in de eigen omgeving. */
    fun selectie(): String {
        val omgeving = verbinding.omgeving.replace("\\", "\\\\").replace("\"", "\\\"")

        return "{dienst=\"berichtenmagazijn\", omgeving=\"$omgeving\", magazijn=\"${magazijn.oin}\"}"
    }

    fun lees(bron: Bronlezer, vraag: String): List<Prometheusreeks?> {
        val antwoord = bron.lees { prometheus.vraag(vraag) }

        if (antwoord.status != "success" || antwoord.data?.resultType != "vector") throw bron.ketenfout("gaf geen geslaagd antwoord")

        // Zo meldt Prometheus dat een deel van de gegevens ontbreekt, en dan kan juist de storing ontbreken.
        if (!antwoord.warnings.isNullOrEmpty()) {
            log.warnf("Prometheus waarschuwde: %s", FoutBeschrijving.saneer(antwoord.warnings.first(), MAX_WAARSCHUWING))

            throw bron.ketenfout("gaf een onvolledig antwoord, met waarschuwingen")
        }

        return bron.verplicht(antwoord.data.result)
    }

    companion object {
        /** Hoe oud een meting mag zijn om het magazijn nog als gemeten te tellen; ruimer dan een gemiste scrape. */
        const val VERS = "2m"

        private const val MAX_WAARSCHUWING = 300
    }
}
