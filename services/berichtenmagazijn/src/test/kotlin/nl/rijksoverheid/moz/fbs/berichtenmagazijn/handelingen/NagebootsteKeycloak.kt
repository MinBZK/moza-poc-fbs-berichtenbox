package nl.rijksoverheid.moz.fbs.berichtenmagazijn.handelingen

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.okJson
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import org.jose4j.jwk.JsonWebKey
import org.jose4j.jwk.JsonWebKeySet
import org.jose4j.jwk.RsaJsonWebKey
import org.jose4j.jwk.RsaJwkGenerator
import org.jose4j.jws.AlgorithmIdentifiers
import org.jose4j.jws.JsonWebSignature
import org.jose4j.jwt.JwtClaims

/** Geeft tokens uit zoals Keycloak, en biedt de sleutels aan op het adres waar Keycloak dat doet. */
class NagebootsteKeycloak : AutoCloseable {

    private val sleutel: RsaJsonWebKey = RsaJwkGenerator.generateJwk(2048).apply { keyId = "een" }

    private val server = WireMockServer(options().dynamicPort()).apply { start() }

    val issuer: String = "${server.baseUrl()}/realms/fbs"

    init {
        server.stubFor(
            get(urlEqualTo("/realms/fbs/protocol/openid-connect/certs"))
                .willReturn(okJson(JsonWebKeySet(sleutel).toJson(JsonWebKey.OutputControlLevel.PUBLIC_ONLY))),
        )
    }

    /** Een geldig token; [wijzig] past de claims aan voordat het getekend wordt. */
    fun token(vararg rollen: String, tekenaar: RsaJsonWebKey = sleutel, wijzig: JwtClaims.() -> Unit = {}): String {
        val claims = JwtClaims().apply {
            issuer = this@NagebootsteKeycloak.issuer
            subject = SUB
            setExpirationTimeMinutesInTheFuture(5f)
            setClaim("azp", CLIENT)
            setClaim("preferred_username", NAAM)
            setClaim("realm_access", mapOf("roles" to rollen.toList()))
            wijzig()
        }

        return JsonWebSignature().apply {
            payload = claims.toJson()
            key = tekenaar.privateKey
            keyIdHeaderValue = tekenaar.keyId
            algorithmHeaderValue = AlgorithmIdentifiers.RSA_USING_SHA256
        }.compactSerialization
    }

    override fun close() = server.stop()

    companion object {
        const val CLIENT = "beheerportaal"

        const val SUB = "6f9c2d1e-0b7a-4a53-9a0e-3a1f5c8e2b44"

        const val NAAM = "alice.kanarie"

        const val OIN = "00000000000000100000"
    }
}
