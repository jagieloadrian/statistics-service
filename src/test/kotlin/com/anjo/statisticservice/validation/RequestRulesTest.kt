package com.anjo.statisticservice.validation

import com.anjo.statisticservice.controller.configureStatusPages
import com.anjo.statisticservice.model.Prefs
import com.anjo.statisticservice.model.Query
import com.anjo.statisticservice.model.definitionJson
import com.anjo.statisticservice.model.dto.Shares
import com.anjo.statisticservice.testutils.json
import com.anjo.statisticservice.testutils.postJson
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private inline fun <reified T : Any> Route.accept(path: String) {
    post(path) {
        call.receive<T>()
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun rules(block: suspend HttpClient.() -> Unit) =
    testApplication {
        application {
            install(ContentNegotiation) { json(definitionJson) }
            configureStatusPages()
            configureRequestValidation()
            routing {
                accept<Prefs>("/prefs")
                accept<Shares>("/shares")
                accept<Query>("/query")
            }
        }
        client.block()
    }

private suspend fun HttpClient.reasons(
    path: String,
    body: String,
): List<String> {
    val response = postJson(path, body)
    if (response.status == HttpStatusCode.NoContent) return emptyList()
    response.status shouldBe HttpStatusCode.BadRequest
    return response
        .json()
        .jsonObject
        .getValue("details")
        .jsonArray
        .map { it.jsonPrimitive.content }
}

private fun long(n: Int) = "x".repeat(n)

class RequestRulesTest :
    FunSpec({
        test("preferences accept only the languages of the app") {
            rules {
                reasons("/prefs", """{"language":"pl"}""") shouldBe emptyList()
                reasons("/prefs", """{"language":"de"}""") shouldBe listOf("language: system | pl | en")
            }
        }

        test("preferences need a known time zone and short dashboard ids") {
            rules {
                reasons("/prefs", "{}") shouldBe emptyList()
                reasons("/prefs", """{"timeZone":"Europe/Warsaw","homeDashboard":"home","favourites":["home"]}""") shouldBe emptyList()
                val favourites = List(201) { "\"${long(64)}\"" }.joinToString(",")
                reasons("/prefs", """{"timeZone":"Mars/Base","homeDashboard":"${long(64)}","favourites":[$favourites]}""") shouldBe
                    listOf(
                        "timeZone: unknown zone 'Mars/Base'",
                        "homeDashboard: at most 63 characters",
                        "favourites: at most 200",
                        "favourites: ids of at most 63 characters",
                    )
                reasons("/shares", """{"groups":["statistics-team-family"]}""") shouldBe emptyList()
                reasons("/shares", """{"groups":["family","statistics-admin","statistics-team-"]}""") shouldBe
                    listOf("groups: only statistics-team-<name> groups")
                val groups = List(51) { "\"statistics-team-$it\"" }.joinToString(",")
                reasons("/shares", """{"groups":[$groups]}""") shouldBe listOf("groups: at most 50")
            }
        }

        test("queries need a dataset, a sane point budget and a readable time range") {
            rules {
                reasons("/query", """{"dataset":"d","measures":[{"field":"x"}],"range":{"last":"PT1H"}}""") shouldBe emptyList()
                reasons("/query", """{"dataset":" ","measures":[{"field":"x"}],"maxPoints":0,"from":"yesterday","to":"today"}""") shouldBe
                    listOf(
                        "dataset: required",
                        "maxPoints: 1..10000",
                        "from/to must be ISO-8601 instants, range.last an ISO-8601 duration",
                    )
                reasons("/query", """{"dataset":"d","measures":[{"field":"x"}],"maxPoints":10001,"range":{"last":"forever"}}""") shouldBe
                    listOf("maxPoints: 1..10000", "from/to must be ISO-8601 instants, range.last an ISO-8601 duration")
            }
        }
    })
