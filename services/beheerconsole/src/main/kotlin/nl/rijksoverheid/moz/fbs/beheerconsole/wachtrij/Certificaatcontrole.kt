package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import org.eclipse.microprofile.config.Config

/** Zoekt de instellingen waarmee een REST-client elk certificaat of elke hostnaam accepteert. */
internal class Certificaatcontrole(private val config: Config) {

    /** De sleutels die de controle van de client met configuratiesleutel [client] uitzetten; leeg als hij controleert. */
    fun uitgezetDoor(client: String): List<String> {
        val eigen = "$REST_CLIENT.$client"
        val naam = tekst("$eigen.tls-configuration-name") ?: tekst("$REST_CLIENT.tls-configuration-name")
        val tls = listOf("quarkus.tls") + naam?.let { listOf("quarkus.tls.$it", "quarkus.tls.\"$it\"") }.orEmpty()
        val clients = listOf(REST_CLIENT, eigen)

        return tls.map { "$it.trust-all" }.filter { schakelaar(it) == true } +
            tls.map { "$it.hostname-verification-algorithm" }.filter { tekst(it).equals("NONE", ignoreCase = true) } +
            clients.map { "$it.verify-host" }.filter { schakelaar(it) == false } +
            clients.map { "$it.hostname-verifier" }.filter { tekst(it).orEmpty().endsWith("NoopHostnameVerifier") }
    }

    // Met de omzetting van Quarkus zelf: die leest ook `1`, `yes` en `on` als aan, en al het andere als uit.
    private fun schakelaar(sleutel: String): Boolean? = config.getOptionalValue(sleutel, Boolean::class.javaObjectType).orElse(null)

    private fun tekst(sleutel: String): String? = config.getOptionalValue(sleutel, String::class.java).map(String::trim).orElse(null)

    private companion object {
        const val REST_CLIENT = "quarkus.rest-client"
    }
}
