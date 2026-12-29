package com.anjo.statisticservice.validation

import com.anjo.statisticservice.testutils.Pg
import com.anjo.statisticservice.testutils.json
import com.anjo.statisticservice.testutils.postJson
import com.anjo.statisticservice.testutils.putJson
import com.anjo.statisticservice.testutils.testApp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private suspend fun HttpResponse.shouldBeBadRequestWith(vararg reasons: String) {
    status shouldBe HttpStatusCode.BadRequest
    val error = json().jsonObject
    error.getValue("error").jsonPrimitive.content shouldBe "bad_request"
    error.getValue("details").jsonArray.map { it.jsonPrimitive.content } shouldContainAll reasons.toList()
}

class RequestValidationTest :
    FunSpec({
        beforeTest { Pg.truncateAll() }

        test("a query without measures, with an unknown bucket and reversed range is rejected") {
            testApp {
                // given
                val query = """{"dataset":"climate","bucket":"2w","from":"2026-10-02T00:00:00Z","to":"2026-10-01T00:00:00Z"}"""

                // when and then
                client.postJson("/api/v3/query", query).shouldBeBadRequestWith(
                    "measures: at least one is required",
                    "bucket: auto | raw | none | 1m | 5m | 10m | 30m | 1h | 6h | 1d",
                    "'to' must be after 'from'",
                )
            }
        }

        test("preferences, shares and definitions are validated before any lookup") {
            testApp {
                client
                    .putJson("/api/v3/me/prefs", """{"units":"furlongs","theme":"neon","accent":"plaid"}""")
                    .shouldBeBadRequestWith(
                        "units: metric | imperial",
                        "theme: system | light | dark",
                        "accent: red | deep-orange | orange | amber | yellow | lime | light-green | green | teal | cyan | light-blue | blue | indigo | deep-purple | purple | pink | brown | blue-grey",
                    )
                client
                    .putJson("/api/v3/datasets/climate", """{"id":"climate","version":2,"measures":[{"name":"ts"}]}""")
                    .shouldBeBadRequestWith("version: must be 1", "name: 'ts' is reserved")
                client
                    .putJson("/api/v3/datasets/climate", """{"id":"climate","label":" ","dimensions":[{"name":"room","label":""}]}""")
                    .shouldBeBadRequestWith(
                        "label: must not be blank",
                        "measures: at least one is required",
                        "room.label: must not be blank",
                    )
                client.putJson("/api/v3/dashboards/home/shares", """{"groups":["admins"]}""").status shouldBe HttpStatusCode.BadRequest
            }
        }

        test("a malformed body answers 400 without echoing it") {
            testApp {
                // when
                val leak = client.putJson("/api/v3/me/prefs", """{"theme":"hunter2-secret-value"""")

                // then
                leak.status shouldBe HttpStatusCode.BadRequest
                leak.bodyAsText() shouldNotContain "hunter2-secret-value"
            }
        }
    })
