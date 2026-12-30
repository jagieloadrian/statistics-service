package com.anjo.statisticservice.service

import com.anjo.statisticservice.exception.ApiException
import com.anjo.statisticservice.model.OidcConfig
import com.anjo.statisticservice.model.OidcDiscovery
import com.anjo.statisticservice.observability.TRACEPARENT_HEADER
import com.anjo.statisticservice.observability.currentTraceparent
import com.auth0.jwk.JwkException
import com.auth0.jwk.JwkProvider
import com.auth0.jwk.JwkProviderBuilder
import com.auth0.jwk.NetworkException
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.auth0.jwt.exceptions.JWTVerificationException
import com.auth0.jwt.interfaces.DecodedJWT
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

private val logger = KotlinLogging.logger {}
private val json = Json { ignoreUnknownKeys = true }
private val CONNECT_TIMEOUT = 2.seconds
private val REQUEST_TIMEOUT = 10.seconds
private const val CLOCK_SKEW_SECONDS = 60L
private const val JWKS_CACHE_SIZE = 10L
private const val JWKS_CACHE_HOURS = 24L
private const val JWKS_FETCHES_PER_MINUTE = 10L
private const val HTTP_OK = 200

class Oidc(
    private val config: OidcConfig,
) {
    private val http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT.toJavaDuration()).build()

    @Volatile
    private var keys: JwkProvider? = null

    suspend fun verify(token: String): DecodedJWT? =
        withContext(Dispatchers.IO) {
            try {
                val decoded = JWT.decode(token)
                (keys().get(decoded.keyId).publicKey as? RSAPublicKey)?.let { key ->
                    JWT
                        .require(Algorithm.RSA256(key, null))
                        .withIssuer(config.issuer)
                        .withAudience(config.clientId)
                        .acceptLeeway(CLOCK_SKEW_SECONDS)
                        .build()
                        .verify(decoded)
                        .takeIf { it.subject != null && it.expiresAt != null }
                }
            } catch (e: NetworkException) {
                throw unavailable(e)
            } catch (e: JwkException) {
                null.also { logger.debug(e) { "Token signed with an unknown key" } }
            } catch (e: JWTVerificationException) {
                null.also { logger.debug(e) { "Token refused" } }
            }
        }

    private fun keys(): JwkProvider =
        keys ?: try {
            JwkProviderBuilder(URI(discover().jwksUri).toURL())
                .timeouts(CONNECT_TIMEOUT.inWholeMilliseconds.toInt(), REQUEST_TIMEOUT.inWholeMilliseconds.toInt())
                .cached(JWKS_CACHE_SIZE, JWKS_CACHE_HOURS, TimeUnit.HOURS)
                .rateLimited(JWKS_FETCHES_PER_MINUTE, 1, TimeUnit.MINUTES)
                .build()
                .also { keys = it }
        } catch (e: Exception) {
            throw unavailable(e)
        }

    private fun discover(): OidcDiscovery {
        val request =
            HttpRequest
                .newBuilder(URI("${config.issuer.trimEnd('/')}/.well-known/openid-configuration"))
                .timeout(REQUEST_TIMEOUT.toJavaDuration())
        currentTraceparent()?.let { request.header(TRACEPARENT_HEADER, it) }
        val response = http.send(request.build(), HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == HTTP_OK) { "discovery answered ${response.statusCode()}" }
        val discovery = json.decodeFromString<OidcDiscovery>(response.body())
        check(discovery.issuer == config.issuer) { "discovery names issuer ${discovery.issuer}, OIDC_ISSUER is ${config.issuer}" }
        return discovery
    }

    private fun unavailable(cause: Exception): ApiException {
        logger.warn { "Sign-in provider ${config.issuer}: $cause" }
        return ApiException(HttpStatusCode.ServiceUnavailable, "unavailable", "Sign-in provider unavailable")
    }
}
