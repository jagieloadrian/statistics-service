package com.anjo.statisticservice.testutils

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant

class FakeOidcProvider(
    announcedIssuer: String? = null,
) {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val key = rsa()
    private val otherKey = rsa()
    val issuer = "http://127.0.0.1:${server.address.port}/application/o/statistics/"
    val clientId = "statistics"
    val config = mapOf("ktor.auth.oidc.issuer" to issuer, "ktor.auth.oidc.clientId" to clientId)

    var lastTraceparent: String? = null
        private set

    init {
        val path = "/application/o/statistics"
        server.createContext("$path/.well-known/openid-configuration") {
            lastTraceparent = it.requestHeaders.getFirst("traceparent")
            it.reply("""{"issuer":"${announcedIssuer ?: issuer}","jwks_uri":"${issuer}jwks/","token_endpoint":"$issuer"}""")
        }
        server.createContext("$path/jwks/") {
            val public = key.public as RSAPublicKey
            val (n, e) = base64(public.modulus) to base64(public.publicExponent)
            it.reply("""{"keys":[{"kty":"RSA","kid":"k1","use":"sig","alg":"RS256","n":"$n","e":"$e"}]}""")
        }
        server.start()
    }

    fun stop() = server.stop(0)

    fun token(
        sub: String?,
        groups: List<String>?,
        name: String? = sub,
        email: String? = sub?.let { "$it@test.local" },
        issuer: String = this.issuer,
        audience: String = clientId,
        expiresAt: Instant? = Clock.System.now() + 5.minutes,
        notBefore: Instant? = null,
        keyId: String = "k1",
        forged: Boolean = false,
    ): String =
        JWT
            .create()
            .withKeyId(keyId)
            .withIssuer(issuer)
            .withAudience(audience)
            .withSubject(sub)
            .withExpiresAt(expiresAt?.toJavaInstant())
            .withNotBefore(notBefore?.toJavaInstant())
            .withClaim("name", name)
            .withClaim("email", email)
            .withClaim("groups", groups)
            .sign((if (forged) otherKey else key).let { Algorithm.RSA256(it.public as RSAPublicKey, it.private as RSAPrivateKey) })
}

private fun rsa(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

private fun base64(number: BigInteger) =
    Base64.getUrlEncoder().withoutPadding().encodeToString(number.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())

private fun HttpExchange.reply(body: String) {
    val bytes = body.toByteArray()
    responseHeaders.add("Content-Type", "application/json")
    sendResponseHeaders(200, bytes.size.toLong())
    responseBody.use { it.write(bytes) }
}
