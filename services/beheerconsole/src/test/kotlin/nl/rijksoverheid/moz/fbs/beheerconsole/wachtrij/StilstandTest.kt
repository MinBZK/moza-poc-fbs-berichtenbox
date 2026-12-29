package nl.rijksoverheid.moz.fbs.beheerconsole.wachtrij

import io.quarkus.arc.Arc
import io.quarkus.rest.client.reactive.QuarkusRestClientBuilder
import io.quarkus.runtime.StartupEvent
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.vertx.core.http.HttpClientOptions
import nl.rijksoverheid.moz.fbs.beheerconsole.Wachttijden
import nl.rijksoverheid.moz.fbs.beheerconsole.aanleveren.Aanleverclient
import nl.rijksoverheid.moz.fbs.beheerconsole.afhankelijkheden.PrometheusClient
import nl.rijksoverheid.moz.fbs.beheerconsole.stelsel.StelselregisterClient
import nl.rijksoverheid.moz.fbs.common.StilstandClientOpties
import nl.rijksoverheid.moz.fbs.testhulp.AfbrekendeServer
import org.eclipse.microprofile.config.ConfigProvider
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.Duration
import kotlin.reflect.KClass

/** Zonder deze grens kost elke klik op een scherm een thread zolang de bron na de headers stilvalt. */
@QuarkusTest
@TestProfile(WachtrijProfiel::class)
class StilstandTest {

    @ParameterizedTest
    @ValueSource(
        classes = [MagazijnClient::class, Aanleverclient::class, ContractenClient::class, PrometheusClient::class, StelselregisterClient::class],
    )
    fun `elke client sluit een stille connection na twee keer zijn eigen read-timeout`(client: Class<*>) {
        val sleutel = client.getAnnotation(RegisterRestClient::class.java).configKey
        val readTimeout = ConfigProvider.getConfig().getValue("quarkus.rest-client.$sleutel.read-timeout", Int::class.javaObjectType)
        val opties: KClass<*> = client.getAnnotation(RegisterProvider::class.java).value
        val grens = (opties.java.getDeclaredConstructor().newInstance() as StilstandClientOpties).getContext(HttpClientOptions::class.java)

        assertEquals(2 * readTimeout, grens.idleTimeout)
    }

    @Test
    fun `de read-timeouts worden bij de start getoetst`() {
        val klassen = Arc.container().beanManager().resolveObserverMethods(StartupEvent()).map { it.beanClass }

        assertTrue(Wachttijden::class.java in klassen, "$klassen")
    }

    @Test
    fun `een magazijn dat na de headers stilvalt houdt de aanroep niet vast`() {
        val half = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 500\r\n\r\n{"

        AfbrekendeServer(half, valtStil = true).use { server ->
            val client = QuarkusRestClientBuilder.newBuilder().baseUri(server.url).build(MagazijnClient::class.java)

            assertTimeoutPreemptively<RuntimeException>(Duration.ofSeconds(20)) {
                assertThrows<RuntimeException> { client.instellingen(null) }
            }
        }
    }
}
