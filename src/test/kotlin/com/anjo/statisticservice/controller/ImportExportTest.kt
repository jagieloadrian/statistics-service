package com.anjo.statisticservice.controller

import com.anjo.statisticservice.testutils.Pg
import com.anjo.statisticservice.testutils.json
import com.anjo.statisticservice.testutils.postJson
import com.anjo.statisticservice.testutils.putJson
import com.anjo.statisticservice.testutils.testApp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

class ImportExportTest :
    FunSpec({
        beforeTest { Pg.truncateAll() }

        suspend fun HttpClient.importFile(name: String) =
            postJson("/api/v3/import", File("definitions/$name.json").readText()).json().toString()

        test("export then import into an empty DB reproduces the documents without credentials") {
            testApp {
                // given
                client.importFile("temperature") shouldBe """{"created":4,"updated":0,"errors":[]}"""
                client.importFile("epidemic") shouldBe """{"created":3,"updated":0,"errors":[]}"""
                val token =
                    client
                        .postJson(
                            "/api/v3/sources/temperature/credential",
                            "",
                        ).json()
                        .jsonObject
                        .getValue("token")
                        .jsonPrimitive.content

                // when
                val exported = client.get("/api/v3/export").bodyAsText()

                // then
                exported shouldNotContain token
                exported shouldNotContain "token"

                // when
                Pg.truncate("records", "definitions", "source_credentials")
                client.postJson("/api/v3/import", exported).json().toString() shouldBe """{"created":7,"updated":0,"errors":[]}"""

                // then
                client.get("/api/v3/export").bodyAsText() shouldBe exported
                client.postJson("/api/v3/import", exported).json().toString() shouldBe """{"created":0,"updated":7,"errors":[]}"""
            }
        }

        test("invalid bundle imports nothing") {
            testApp {
                // given
                val bundle = """{"version":1,
                "datasets":[{"id":"ok","measures":[{"name":"v"}]}],
                "sources":[{"id":"bad","dataset":"missing"}]}"""

                // when
                val r = client.postJson("/api/v3/import", bundle)

                // then
                r.status shouldBe HttpStatusCode.BadRequest
                r
                    .json()
                    .jsonObject
                    .getValue("errors")
                    .jsonArray
                    .map { it.jsonPrimitive.content } shouldBe
                    listOf("source bad: Unknown dataset 'missing'")
                client
                    .get("/api/v3/datasets")
                    .json()
                    .jsonArray.size shouldBe 0
            }
        }

        test("removing a referenced measure or deleting a used dataset needs force") {
            testApp {
                // given
                client.importFile("temperature")
                val withoutHumidity = """{"id":"temperature","measures":[{"name":"temperature"}],"dimensions":[{"name":"device"}]}"""

                // when
                val r = client.putJson("/api/v3/datasets/temperature", withoutHumidity)

                // then
                r.status shouldBe HttpStatusCode.Conflict
                r
                    .json()
                    .jsonObject
                    .getValue("details")
                    .jsonArray
                    .map { it.jsonPrimitive.content } shouldBe
                    listOf("temperature/climate", "source oled-with-temp", "source temperature")
                client.putJson("/api/v3/datasets/temperature?force=true", withoutHumidity).status shouldBe HttpStatusCode.OK

                // given
                val token =
                    client
                        .postJson(
                            "/api/v3/sources/temperature/credential",
                            "",
                        ).json()
                        .jsonObject
                        .getValue("token")
                        .jsonPrimitive.content
                client.postJson(
                    "/api/v2/ingest/temperature",
                    """{"deviceId":"d","timestamp":"2099-01-01T00:00:00Z","temperature":1}""",
                    token,
                )

                // when and then
                client.delete("/api/v3/datasets/temperature").status shouldBe HttpStatusCode.Conflict
                client.delete("/api/v3/datasets/temperature?force=true").status shouldBe HttpStatusCode.OK

                // given
                client.putJson("/api/v3/datasets/temperature", withoutHumidity)
                val query =
                    """{"dataset":"temperature","measures":[{"field":"temperature"}],"bucket":"raw",""" +
                        """"from":"2098-01-01T00:00:00Z","to":"2100-01-01T00:00:00Z"}"""

                // when and then
                client
                    .postJson("/api/v3/query", query)
                    .json()
                    .jsonObject
                    .getValue("series")
                    .jsonArray.size shouldBe 0
            }
        }
    })
