package com.anjo.statisticservice.controller

import com.anjo.statisticservice.model.EDITOR
import com.anjo.statisticservice.model.VIEWER
import com.anjo.statisticservice.testutils.Pg
import com.anjo.statisticservice.testutils.json
import com.anjo.statisticservice.testutils.postJson
import com.anjo.statisticservice.testutils.putJson
import com.anjo.statisticservice.testutils.testApp
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

private const val FAMILY = "statistics-team-family"

class AccessControlTest :
    FunSpec({
        beforeTest { Pg.truncateAll() }

        fun dashboard(
            id: String,
            visibility: String,
            dataset: String,
        ) =
            """{"id":"$id","visibility":"$visibility","widgets":[{"id":"w","type":"stat","query":{"dataset":"$dataset","measures":[{"field":"temperature"}]}}]}"""

        fun query(dataset: String) = """{"dataset":"$dataset","measures":[{"field":"temperature"}],"bucket":"none"}"""

        suspend fun HttpClient.ids(path: String) =
            get(path).json().jsonArray.map {
                it.jsonObject
                    .getValue("id")
                    .jsonPrimitive.content
            }

        infix fun HttpResponse.expect(code: HttpStatusCode) =
            withClue("${call.request.method.value} ${call.request.url.encodedPath}") {
                status shouldBe
                    code
            }

        test("roles and dashboard visibility") {
            testApp {
                // given
                client.postJson("/api/v3/import", File("definitions/temperature.json").readText()) expect OK
                client.putJson("/api/v3/datasets/secret", """{"id":"secret","measures":[{"name":"temperature"}]}""") expect OK
                val editor = signedIn("editor", EDITOR, FAMILY)
                val viewer = signedIn("viewer", VIEWER, FAMILY)
                val outsider = signedIn("outsider", VIEWER, "statistics-team-work")
                val otherEditor = signedIn("other", EDITOR, FAMILY)

                // when and then
                anonymous.get("/api/v3/dashboards") expect Unauthorized
                anonymous.postJson("/api/v3/query", query("temperature")) expect Unauthorized
                anonymous.get("/api/v3/export") expect Unauthorized

                // when and then
                editor.putJson("/api/v3/dashboards/ed-private", dashboard("ed-private", "private", "secret")) expect OK
                editor.putJson("/api/v3/dashboards/ed-shared", dashboard("ed-shared", "groups", "temperature")) expect OK
                editor.putJson("/api/v3/dashboards/ed-shared/shares", """{"groups":["$FAMILY"]}""") expect OK
                editor.putJson("/api/v3/dashboards/temperature", dashboard("temperature", "all", "temperature")) expect Forbidden
                editor.delete("/api/v3/dashboards/temperature") expect Forbidden
                editor.get("/api/v3/sources") expect Forbidden
                editor.get("/api/v3/sources/temperature/status") expect Forbidden
                editor.putJson("/api/v3/datasets/secret", """{"id":"secret"}""") expect Forbidden
                editor.postJson("/api/v3/import", "{}") expect Forbidden
                editor.get("/api/v3/datasets") expect OK
                editor.postJson("/api/v3/query", query("secret")) expect OK
                editor.ids("/api/v3/dashboards") shouldBe listOf("ed-private", "ed-shared", "temperature")
                editor
                    .get("/api/v3/export")
                    .json()
                    .jsonObject
                    .getValue("sources")
                    .jsonArray.size shouldBe 0

                // when and then
                viewer.ids("/api/v3/dashboards") shouldBe listOf("ed-shared", "temperature")
                viewer.get("/api/v3/dashboards/ed-private") expect Forbidden
                viewer.get("/api/v3/dashboards/ed-shared") expect OK
                outsider.ids("/api/v3/dashboards") shouldBe listOf("temperature")
                outsider.get("/api/v3/dashboards/ed-shared") expect Forbidden
                listOf(editor to true, client to true, otherEditor to false, viewer to false).forEach { (user, expected) ->
                    user
                        .get("/api/v3/dashboards/ed-shared")
                        .json()
                        .jsonObject
                        .getValue("canEdit")
                        .jsonPrimitive.boolean shouldBe expected
                }
                otherEditor.putJson("/api/v3/dashboards/ed-shared", dashboard("ed-shared", "all", "temperature")) expect Forbidden
                viewer.putJson("/api/v3/dashboards/ed-shared", dashboard("ed-shared", "groups", "temperature")) expect Forbidden
                viewer.putJson("/api/v3/dashboards/ed-shared/shares", """{"groups":[]}""") expect Forbidden
                viewer.putJson("/api/v3/dashboards/new", dashboard("new", "private", "temperature")) expect Forbidden
                viewer.postJson("/api/v3/query", query("temperature")) expect OK
                viewer.postJson("/api/v3/query", query("secret")) expect Forbidden
                viewer.get("/api/v3/datasets/temperature/dimensions/device/values") expect OK
                viewer.get("/api/v3/datasets/secret/dimensions/device/values") expect Forbidden
                viewer.get("/api/v3/datasets/temperature") expect OK
                viewer.get("/api/v3/datasets") expect Forbidden
                listOf(
                    "/api/v3/sources",
                    "/api/v3/sources/temperature",
                    "/api/v3/sources/temperature/status",
                    "/api/v3/export",
                ).forEach { viewer.get(it) expect Forbidden }
                viewer.postJson("/api/v3/sources/temperature/credential", "") expect Forbidden
                viewer.postJson("/api/v3/import", "{}") expect Forbidden

                // when and then
                client.ids("/api/v3/dashboards") shouldBe listOf("ed-private", "ed-shared", "temperature")
                client.putJson("/api/v3/dashboards/ed-private", dashboard("ed-private", "private", "secret")) expect OK
                client.get("/api/v3/sources/temperature/status") expect OK
                client.postJson("/api/v3/query", query("nope")) expect BadRequest
            }
        }
    })
