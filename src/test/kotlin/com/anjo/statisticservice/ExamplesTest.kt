package com.anjo.statisticservice

import com.anjo.statisticservice.model.Bundle
import com.anjo.statisticservice.model.Channel
import com.anjo.statisticservice.model.Dashboard
import com.anjo.statisticservice.model.Dataset
import com.anjo.statisticservice.model.PUSH_CHANNEL
import com.anjo.statisticservice.model.Query
import com.anjo.statisticservice.model.Source
import com.anjo.statisticservice.model.definitionJson
import com.anjo.statisticservice.testutils.Pg
import com.anjo.statisticservice.testutils.json
import com.anjo.statisticservice.testutils.postJson
import com.anjo.statisticservice.testutils.putJson
import com.anjo.statisticservice.testutils.testApp
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ExamplesTest :
    FunSpec({
        beforeTest { Pg.truncateAll() }

        suspend fun HttpClient.load(bundle: Bundle): Map<String, String> {
            bundle.datasets.forEach {
                putJson("/api/v3/datasets/${it.id}", definitionJson.encodeToString(Dataset.serializer(), it)).status shouldBe
                    HttpStatusCode.OK
            }
            bundle.sources.forEach {
                putJson("/api/v3/sources/${it.id}", definitionJson.encodeToString(Source.serializer(), it)).status shouldBe
                    HttpStatusCode.OK
            }
            bundle.dashboards.forEach {
                putJson("/api/v3/dashboards/${it.id}", definitionJson.encodeToString(Dashboard.serializer(), it)).status shouldBe
                    HttpStatusCode.OK
            }
            return bundle.sources.associate {
                it.id to
                    postJson("/api/v3/sources/${it.id}/credential", "")
                        .json()
                        .jsonObject
                        .getValue("token")
                        .jsonPrimitive.content
            }
        }

        suspend fun HttpClient.widgets(
            d: Dashboard,
            vars: Map<String, String>,
            from: Instant,
            to: Instant,
        ): Map<String, List<Pair<JsonObject, List<List<String>>>>> {
            fun sub(v: String) = if (v.startsWith("$")) vars.getValue(v.drop(1)) else v
            return d.widgets.associate { w ->
                val q =
                    w.query.copy(
                        filter =
                            w.query.filter.mapValues { (_, vs) ->
                                vs.map(::sub)
                            },
                        bucket = sub(w.query.bucket),
                        from = from.toString(),
                        to = to.toString(),
                    )
                val r = postJson("/api/v3/query", definitionJson.encodeToString(Query.serializer(), q))
                r.status shouldBe HttpStatusCode.OK
                w.id to
                    r.json().jsonObject.getValue("series").jsonArray.map { s ->
                        s.jsonObject.getValue("dims").jsonObject to
                            s.jsonObject
                                .getValue("rows")
                                .jsonArray
                                .map { row -> row.jsonArray.map { it.jsonPrimitive.content } }
                    }
            }
        }

        fun bundle(name: String) = definitionJson.decodeFromString(Bundle.serializer(), File("definitions/$name.json").readText())

        fun payload(name: String) =
            Json.parseToJsonElement(checkNotNull(javaClass.getResource("/payloads/$name.json")).readText()).jsonObject

        fun JsonObject.with(
            path: String,
            v: Any,
        ): JsonObject {
            val head = path.substringBefore('.')
            val rest = path.substringAfter('.', "")
            val value: JsonElement =
                if (rest.isNotEmpty()) {
                    getValue(head).jsonObject.with(rest, v)
                } else {
                    when (v) {
                        is Number -> JsonPrimitive(v)
                        else -> JsonPrimitive(v.toString())
                    }
                }
            return JsonObject(this + (head to value))
        }

        test("temperature bundle") {
            testApp {
                // given
                val b = bundle("temperature")
                val token = client.load(b).getValue("temperature")
                val now = Instant.fromEpochSeconds(Clock.System.now().epochSeconds)
                val t = listOf(30, 20, 10).map { now - it.minutes }
                val sample = payload("temperature")
                listOf(10.0 to 20.0, 12.0 to 30.0, 14.0 to 40.0).forEachIndexed { i, (temp, hum) ->
                    client
                        .postJson(
                            "/api/v2/ingest/temperature",
                            sample
                                .with("timestamp", t[i])
                                .with("temperature", temp)
                                .with("humidity", hum)
                                .toString(),
                            token,
                        ).status shouldBe HttpStatusCode.OK
                }
                client.postJson(
                    "/api/v2/ingest/temperature",
                    sample
                        .with("deviceId", "other")
                        .with("timestamp", t[0])
                        .with("temperature", 50)
                        .toString(),
                    token,
                )

                // when
                val w = client.widgets(b.dashboards.single(), mapOf("device" to "RPI_Pico_2w_1", "bucket" to "raw"), now - 1.hours, now)

                // then
                w.getValue("devices").associate { (dims, rows) -> dims.getValue("device").jsonPrimitive.content to rows } shouldBe
                    mapOf(
                        "RPI_Pico_2w_1" to listOf(listOf(t[0].toString(), t[2].toString(), "14.0")),
                        "other" to listOf(listOf(t[0].toString(), t[0].toString(), "50.0")),
                    )
                w.getValue("climate").single().second shouldBe
                    listOf(
                        listOf(t[0].toString(), "10.0", "20.0"),
                        listOf(t[1].toString(), "12.0", "30.0"),
                        listOf(t[2].toString(), "14.0", "40.0"),
                    )
                w.getValue("summary").single().second shouldBe listOf(listOf("10.0", "12.0", "14.0"))
            }
        }

        test("epidemic bundle") {
            testApp {
                // given
                val b = bundle("epidemic")
                val token = client.load(b).getValue("epidemic")
                val sample = payload("epidemic")
                listOf(Triple(10, 0, 0), Triple(30, 5, 1), Triple(20, 40, 4)).forEachIndexed { i, (inf, rec, dead) ->
                    val p =
                        sample
                            .with("meta.generation", i + 1)
                            .with("meta.timestamp", "2026-01-05T15:3$i:00")
                            .with("state.infected", inf)
                            .with("state.recovered", rec)
                            .with("state.dead", dead)
                    client.postJson("/api/v2/ingest/epidemic", p.toString(), token).json().toString() shouldBe
                        """{"accepted":4,"duplicates":0}"""
                }

                // when
                val w =
                    client.widgets(
                        b.dashboards.single(),
                        mapOf("run" to "5"),
                        Instant.parse("2026-01-05T00:00:00Z"),
                        Instant.parse("2026-01-06T00:00:00Z"),
                    )

                // then
                val (runDims, runRows) = w.getValue("runs").single()
                runDims.toString() shouldBe """{"run":"5","device":"RPI_Pico_2w_1"}"""
                runRows shouldBe listOf(listOf("2026-01-05T15:30:00Z", "2026-01-05T15:32:00Z", "263.0", "3.0", "30.0"))
                w
                    .getValue("timeline")
                    .single()
                    .second
                    .map { it.take(3) } shouldBe
                    listOf(
                        listOf("2026-01-05T15:30:00Z", "1.0", "45.0"),
                        listOf("2026-01-05T15:31:00Z", "2.0", "45.0"),
                        listOf("2026-01-05T15:32:00Z", "3.0", "45.0"),
                    )
                val summary =
                    w
                        .getValue("summary")
                        .single()
                        .second
                        .single()
                summary.dropLast(1) shouldBe listOf("30.0", "2.0", "40.0", "4.0")
                summary.last().toDouble() shouldBe (44.0 / 263).plusOrMinus(1e-9)
            }
        }

        test("home-assistant bundle") {
            testApp {
                // given
                val b = bundle("home-assistant")
                client.load(b)
                val pushed = b.copy(sources = b.sources.map { it.copy(channel = Channel(PUSH_CHANNEL)) })
                val token = client.load(pushed).getValue("home-assistant")
                val room = """{"statistic_id":"sensor.room","name":"Room temperature","category":"climate","unit":"°C"}"""
                val plug = """{"statistic_id":"sensor.plug","name":"Plug power","area":"Kitchen","category":"energy","unit":"W"}"""
                val rows =
                    listOf(
                        """{"ts":"2026-01-05T15:00:00Z","dims":$room,"vals":{"mean":21.0,"min":20.5,"max":21.5}}""",
                        """{"ts":"2026-01-05T15:05:00Z","dims":$room,"vals":{"mean":22.0,"min":21.5,"max":22.5}}""",
                        """{"ts":"2026-01-05T15:00:00Z","dims":$plug,"vals":{"mean":60.0}}""",
                    )

                // when
                val first = rows.map { client.postJson("/api/v2/ingest/home-assistant", it, token).json().toString() }
                val resent = client.postJson("/api/v2/ingest/home-assistant", rows[0], token).json().toString()
                val w =
                    client.widgets(
                        b.dashboards.first(),
                        mapOf("sensor" to "Room temperature", "bucket" to "raw"),
                        Instant.parse("2026-01-05T00:00:00Z"),
                        Instant.parse("2026-01-06T00:00:00Z"),
                    )

                // then
                first shouldBe List(3) { """{"accepted":1,"duplicates":0}""" }
                resent shouldBe """{"accepted":0,"duplicates":1}"""

                fun names(widget: String) = w.getValue(widget).map { (dims, _) -> dims.getValue("name").jsonPrimitive.content }
                names("temperature") shouldBe listOf("Room temperature")
                names("power") shouldBe listOf("Plug power")
                names("humidity") shouldBe emptyList()
                val kitchen =
                    client.widgets(
                        b.dashboards.last(),
                        mapOf("room" to "Kitchen", "bucket" to "1h"),
                        Instant.parse("2026-01-05T00:00:00Z"),
                        Instant.parse("2026-01-06T00:00:00Z"),
                    )
                kitchen.filterValues { it.isNotEmpty() }.keys shouldBe setOf("power", "now")
                val (dims, points) = w.getValue("trend").single()
                dims.getValue("unit").jsonPrimitive.content shouldBe "°C"
                points shouldBe
                    listOf(
                        listOf("2026-01-05T15:00:00Z", "21.0", "null"),
                        listOf("2026-01-05T15:05:00Z", "22.0", "null"),
                    )
            }
        }
    })
