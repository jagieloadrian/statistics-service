package com.anjo.statisticservice.controller

import com.anjo.statisticservice.testutils.FakeOidcProvider
import com.anjo.statisticservice.testutils.Pg
import com.anjo.statisticservice.testutils.TestApp
import com.anjo.statisticservice.testutils.identityProvider
import com.anjo.statisticservice.testutils.json
import com.anjo.statisticservice.testutils.postJson
import com.anjo.statisticservice.testutils.putJson
import com.anjo.statisticservice.testutils.testApp
import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

private const val ME = "/api/v3/me"
private val VIEWERS = listOf("statistics-viewer")

private suspend fun TestApp.me(token: String): HttpResponse = anonymous.get(ME) { header(HttpHeaders.Authorization, "Bearer $token") }

private suspend fun HttpResponse.body(): JsonObject = json().jsonObject

private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

class TokenAuthTest :
    FunSpec({
        beforeTest { Pg.truncateAll() }

        test("the client learns issuer, client id and scope without signing in") {
            testApp {
                val oidc =
                    anonymous
                        .get("/api/v3/auth/config")
                        .body()
                        .getValue("oidc")
                        .jsonObject
                oidc.text("issuer") shouldBe identityProvider.issuer
                oidc.text("clientId") shouldBe "statistics"
                oidc.text("scope") shouldBe "openid email profile"
            }
        }

        test("identity, role and teams come from the token, foreign groups are ignored") {
            testApp {
                // given
                val groups = listOf("family", "statistics-viewer", "statistics-team-family", "statistics-editor", "admins")

                // when
                val me = me(identityProvider.token("alice", groups, name = "Alice")).body()

                // then
                me.text("sub") shouldBe "alice"
                me.text("name") shouldBe "Alice"
                me.text("email") shouldBe "alice@test.local"
                me.text("role") shouldBe "editor"
                me.getValue("teams").jsonArray.map { it.jsonPrimitive.content } shouldBe listOf("statistics-team-family")
            }
        }

        test("a token without name and e-mail falls back to the subject") {
            testApp {
                val me = me(identityProvider.token("alice", VIEWERS, name = null, email = null)).body()
                me.text("name") shouldBe "alice"
                ("email" in me) shouldBe false
            }
        }

        test("no token, a broken one or one meant for somebody else gives 401 with an ApiError") {
            testApp {
                // given
                val now = Clock.System.now()
                val hmac =
                    JWT
                        .create()
                        .withKeyId("k1")
                        .withSubject("eve")
                        .withClaim("groups", listOf("statistics-admin"))
                        .sign(Algorithm.HMAC256("k"))
                val refused =
                    mapOf(
                        "garbage" to "nope",
                        "expired" to identityProvider.token("eve", VIEWERS, expiresAt = now - 2.minutes),
                        "no expiry" to identityProvider.token("eve", VIEWERS, expiresAt = null),
                        "not valid yet" to identityProvider.token("eve", VIEWERS, notBefore = now + 2.minutes),
                        "wrong issuer" to identityProvider.token("eve", VIEWERS, issuer = "https://elsewhere.example.com/"),
                        "wrong audience" to identityProvider.token("eve", VIEWERS, audience = "vaultwarden"),
                        "forged signature" to identityProvider.token("eve", VIEWERS, forged = true),
                        "unknown key" to identityProvider.token("eve", VIEWERS, keyId = "k2"),
                        "no subject" to identityProvider.token(null, VIEWERS),
                        "symmetric algorithm" to hmac,
                    )

                // when and then
                anonymous.get(ME).body().text("error") shouldBe "unauthorized"
                refused.filterValues { me(it).status != HttpStatusCode.Unauthorized }.keys.shouldBeEmpty()
                me("nope").body().text("error") shouldBe "unauthorized"
            }
        }

        test("a valid token without a role gives 403 with an ApiError") {
            testApp {
                val withoutRole = listOf(null, emptyList(), listOf("admins"), listOf("statistics-team-family", "statistics-boss"))
                withoutRole.forEach { groups ->
                    withClue("$groups") {
                        val response = me(identityProvider.token("olaf", groups))
                        response.status shouldBe HttpStatusCode.Forbidden
                        response.body().text("message") shouldBe "Your account has no Statistics role"
                    }
                }
            }
        }

        test("a role change takes effect with the next token") {
            testApp {
                signedIn("bob", "viewer").get("/api/v3/datasets").status shouldBe HttpStatusCode.Forbidden
                signedIn("bob", "editor").get("/api/v3/datasets").status shouldBe HttpStatusCode.OK
            }
        }

        test("preferences follow the subject, not the e-mail or name") {
            testApp {
                // given
                signedIn("alice", "viewer").putJson("/api/v3/me/prefs", """{"theme":"dark","units":"imperial"}""").status shouldBe
                    HttpStatusCode.OK
                signedIn("alice", "viewer").putJson("/api/v3/me/prefs", """{"theme":"light"}""").status shouldBe HttpStatusCode.OK

                // when
                val renamed = me(identityProvider.token("alice", VIEWERS, name = "New", email = "new@test.local")).body()
                val impostor = me(identityProvider.token("mallory", VIEWERS, name = "alice", email = "alice@test.local")).body()

                // then
                renamed.getValue("prefs").jsonObject.text("theme") shouldBe "light"
                renamed.getValue("prefs").jsonObject.text("units") shouldBe "metric"
                impostor.getValue("prefs").jsonObject.text("theme") shouldBe "system"
            }
        }

        test("an unreachable provider or one naming another issuer is 503, not 401") {
            // given
            val gone = FakeOidcProvider().also { it.stop() }
            val lying = FakeOidcProvider(announcedIssuer = "https://elsewhere.example.com/")

            // when and then
            listOf(gone, lying).forEach { provider ->
                testApp(provider.config) {
                    val response = me(provider.token("alice", VIEWERS))
                    response.status shouldBe HttpStatusCode.ServiceUnavailable
                    response.headers[HttpHeaders.RetryAfter].shouldNotBeNull()
                }
            }
            lying.stop()
        }

        test("source tokens and user tokens do not replace each other") {
            testApp {
                // given
                client.putJson("/api/v3/datasets/climate", """{"id":"climate","measures":[{"name":"temp"}]}""")
                client.putJson("/api/v3/sources/pico", """{"id":"pico","dataset":"climate"}""")
                val source = client.postJson("/api/v3/sources/pico/credential", "").body().text("token")
                val record = """{"ts":"2026-12-29T00:00:00Z","dims":{},"vals":{"temp":21.5}}"""

                // when and then
                anonymous.postJson("/api/v2/ingest/pico", record, source).status shouldBe HttpStatusCode.OK
                anonymous
                    .postJson(
                        "/api/v2/ingest/pico",
                        record,
                        identityProvider.token("admin", listOf("statistics-admin")),
                    ).status shouldBe
                    HttpStatusCode.Unauthorized
                me(source).status shouldBe HttpStatusCode.Unauthorized
            }
        }

        test("discovery carries the trace id of the incoming request") {
            // given
            val provider = FakeOidcProvider()
            val traceId = "4bf92f3577b34da6a3ce929d0e0e4736"

            // when
            testApp(provider.config) {
                anonymous.get(ME) {
                    header(HttpHeaders.Authorization, "Bearer ${provider.token("alice", VIEWERS)}")
                    header("traceparent", "00-$traceId-00f067aa0ba902b7-01")
                }
            }

            // then
            provider.lastTraceparent.shouldNotBeNull() shouldStartWith "00-$traceId-"
            provider.stop()
        }

        test("the local profile signs in its fixed user without a provider or a token") {
            val local =
                mapOf(
                    "ktor.auth.oidc.issuer" to "",
                    "ktor.auth.oidc.clientId" to "",
                    "ktor.auth.localUser.name" to "local",
                    "ktor.auth.localUser.groups" to "statistics-admin, statistics-team-family",
                )
            testApp(local) {
                ("oidc" in anonymous.get("/api/v3/auth/config").body()) shouldBe false
                val me = anonymous.get(ME).body()
                me.text("sub") shouldBe "local"
                me.text("role") shouldBe "admin"
                me.getValue("teams").jsonArray.size shouldBe 1
            }
        }
    })
