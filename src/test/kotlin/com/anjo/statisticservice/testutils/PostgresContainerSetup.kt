package com.anjo.statisticservice.testutils

import com.anjo.statisticservice.db.Db
import com.anjo.statisticservice.model.ADMIN
import io.ktor.client.HttpClient
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.config.mergeWith
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.DriverManager

object Pg {
    val container: PostgreSQLContainer = PostgreSQLContainer("postgres:16").apply { start() }

    init {
        db().close()
    }

    fun db() = Db(container.jdbcUrl, container.username, container.password)

    fun config() =
        MapApplicationConfig(
            "ktor.db.url" to container.jdbcUrl,
            "ktor.db.user" to container.username,
            "ktor.db.password" to container.password,
            *identityProvider.config.toList().toTypedArray(),
        )

    fun truncateAll() = truncate("records", "record_hours", "definitions", "source_credentials", "dashboard_group_shares", "user_prefs")

    fun truncate(vararg tables: String) = sql("TRUNCATE ${tables.joinToString()}")

    fun sql(statement: String) {
        DriverManager.getConnection(container.jdbcUrl, container.username, container.password).use { c ->
            c.createStatement().use { it.execute(statement) }
        }
    }

    fun strings(query: String): List<String> =
        DriverManager.getConnection(container.jdbcUrl, container.username, container.password).use { c ->
            c.createStatement().executeQuery(query).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
        }
}

val identityProvider = FakeOidcProvider()

class TestApp(
    private val builder: ApplicationTestBuilder,
) {
    val anonymous get() = builder.client
    val client = signedIn("admin", ADMIN)

    fun signedIn(
        sub: String,
        role: String,
        vararg teams: String,
    ): HttpClient = builder.clientWithToken(identityProvider.token(sub, listOf("statistics-$role") + teams))
}

fun testApp(
    extraConfig: Map<String, String> = emptyMap(),
    block: suspend TestApp.() -> Unit,
) = testApplication {
    environment {
        config =
            ApplicationConfig("application-test.yaml").mergeWith(Pg.config()).mergeWith(MapApplicationConfig(extraConfig.toList()))
    }
    startApplication()
    TestApp(this).block()
}

private fun ApplicationTestBuilder.clientWithToken(token: String): HttpClient {
    val bearer =
        createClientPlugin("userToken") {
            onRequest { req, _ ->
                if (HttpHeaders.Authorization !in req.headers) req.headers[HttpHeaders.Authorization] = "Bearer $token"
            }
        }
    return createClient { install(bearer) }
}

private fun HttpRequestBuilder.json(
    body: String,
    token: String?,
) {
    contentType(ContentType.Application.Json)
    setBody(body)
    token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
}

suspend fun HttpClient.putJson(
    path: String,
    body: String,
    token: String? = null,
) = put(path) { json(body, token) }

suspend fun HttpClient.postJson(
    path: String,
    body: String,
    token: String? = null,
) = post(path) { json(body, token) }

suspend fun HttpResponse.json(): JsonElement = Json.parseToJsonElement(bodyAsText())
