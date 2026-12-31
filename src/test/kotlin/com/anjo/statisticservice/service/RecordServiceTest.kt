package com.anjo.statisticservice.service

import com.anjo.statisticservice.db.Records
import com.anjo.statisticservice.exception.ApiException
import com.anjo.statisticservice.model.Dataset
import com.anjo.statisticservice.model.Dimension
import com.anjo.statisticservice.model.HOURLY_AGGREGATIONS
import com.anjo.statisticservice.model.MAX_ROWS
import com.anjo.statisticservice.model.Measure
import com.anjo.statisticservice.model.MeasureType
import com.anjo.statisticservice.model.Query
import com.anjo.statisticservice.model.QueryMeasure
import com.anjo.statisticservice.model.Record
import com.anjo.statisticservice.model.dto.DimensionValue
import com.anjo.statisticservice.model.dto.IngestResult
import com.anjo.statisticservice.model.dto.QueryResult
import com.anjo.statisticservice.repository.RecordRepository
import com.anjo.statisticservice.testutils.Pg
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class RecordServiceTest :
    FunSpec({
        val db = Pg.db()
        val store = RecordService(db)
        val base = Instant.parse("2026-10-27T10:00:00Z")
        val now = Instant.parse("2026-10-27T12:00:00Z")
        val ds =
            Dataset(
                id = "t",
                measures = listOf(Measure("temp"), Measure("gen")),
                dimensions = listOf(Dimension("device")),
                calculated = mapOf("ratio" to "temp / gen"),
                retentionDays = 1,
            )

        beforeTest { Pg.truncateAll() }

        afterSpec { db.close() }

        fun rec(
            atSeconds: Int,
            device: String,
            temp: Double,
            ident: String? = null,
            ts: Instant = base + atSeconds.seconds,
        ) = Record("t", ts, false, mapOf("device" to device), mapOf("temp" to JsonPrimitive(temp)), ident)

        suspend fun q(
            bucket: String,
            vararg m: QueryMeasure,
            groupBy: List<String> = emptyList(),
            filter: Map<String, List<String>> = emptyMap(),
            maxPoints: Int = 1000,
            to: Instant = now,
        ) = store.query(
            Query("t", m.toList(), filter, groupBy, base.toString(), to.toString(), bucket = bucket, maxPoints = maxPoints),
            ds,
            now,
        )

        fun QueryResult.cells() = series.map { s -> s.rows.map { row -> row.map { it.jsonPrimitive.content } } }

        suspend fun seed() = store.insert(listOf(rec(40, "a", 3.0), rec(10, "a", 1.0), rec(70, "a", 5.0)))

        test("insert counts duplicates by identity") {
            store.insert(listOf(rec(0, "a", 1.0, "k1"), rec(1, "a", 2.0, "k1"), rec(2, "a", 3.0))) shouldBe IngestResult(2, 1)
            store.insert(listOf(rec(0, "a", 1.0, "k1"))) shouldBe IngestResult(0, 1)
        }

        test("raw query is ordered by ts") {
            // given
            seed()

            // when
            val r = q("raw", QueryMeasure("temp"))

            // then
            r.bucket shouldBe "raw"
            r.series.single().columns shouldBe listOf("ts", "temp")
            r.cells() shouldBe
                listOf(
                    listOf(
                        listOf("2026-10-27T10:00:10Z", "1.0"),
                        listOf("2026-10-27T10:00:40Z", "3.0"),
                        listOf("2026-10-27T10:01:10Z", "5.0"),
                    ),
                )
        }

        test("buckets apply every aggregation") {
            // given
            seed()
            val aggs = listOf("count", "sum", "avg", "min", "max", "first", "last").map { QueryMeasure("temp", it) }.toTypedArray()

            // when
            val minute = q("1m", *aggs)

            // then
            minute.series.single().columns shouldBe
                listOf("ts", "temp_count", "temp_sum", "temp_avg", "temp_min", "temp_max", "temp_first", "temp_last")
            minute.cells() shouldBe
                listOf(
                    listOf(
                        listOf("2026-10-27T10:00:00Z", "2", "4.0", "2.0", "1.0", "3.0", "1.0", "3.0"),
                        listOf("2026-10-27T10:01:00Z", "1", "5.0", "5.0", "5.0", "5.0", "5.0", "5.0"),
                    ),
                )
            q("1h", *aggs).cells() shouldBe listOf(listOf(listOf("2026-10-27T10:00:00Z", "3", "9.0", "3.0", "1.0", "5.0", "1.0", "5.0")))
        }

        test("daily buckets start at midnight UTC in any database time zone") {
            store.insert(listOf(rec(0, "a", 1.0)))
            q("1d", QueryMeasure("temp", "avg")).cells() shouldBe listOf(listOf(listOf("2026-10-27T00:00:00Z", "1.0")))
        }

        test("a filter without allowed values matches nothing") {
            store.insert(listOf(rec(0, "a", 1.0)))
            q("raw", QueryMeasure("temp"), filter = mapOf("device" to emptyList())).cells() shouldBe emptyList()
        }

        test("hourly rollups return the same numbers as the records") {
            // given
            fun sample(
                minute: Int,
                device: String,
                vals: Map<String, Double>,
            ) = Record(
                "t",
                base + minute.minutes,
                false,
                mapOf("device" to device),
                vals.mapValues { JsonPrimitive(it.value) },
                "$device$minute",
            )
            val records =
                (0..400).map { i ->
                    sample(
                        i,
                        if (i % 3 ==
                            0
                        ) {
                            "a"
                        } else {
                            "b"
                        },
                        mapOf("temp" to i * 7.0 % 50, "gen" to i.toDouble()).filterKeys { it == "temp" || i % 4 == 0 },
                    )
                } + sample(500, "c", mapOf("gen" to 1.0))
            records.shuffled(Random(1)).chunked(37).forEach { store.insert(it) }
            store.insert(records.take(50)) shouldBe IngestResult(0, 50)
            val measures = listOf("temp", "gen").flatMap { f -> HOURLY_AGGREGATIONS.map { QueryMeasure(f, it) } }
            val ranges = listOf(0 to 600, 13 to 387, 10 to 50, 10 to 70, 60 to 61, 30 to 120)

            // when and then
            for ((from, to) in ranges) {
                for (bucket in listOf("1h", "6h", "1d")) {
                    for (groupBy in listOf(emptyList(), listOf("device"))) {
                        for (filter in listOf(emptyMap(), mapOf("device" to listOf("a", "c")))) {
                            suspend fun run(m: List<QueryMeasure>) =
                                store.query(
                                    Query("t", m, filter, groupBy, "${base + from.minutes}", "${base + to.minutes}", bucket = bucket),
                                    ds,
                                    now,
                                )
                            val fromHours = run(measures)
                            val fromRecords = run(measures + QueryMeasure("ts", "max"))
                            withClue("$from..$to $bucket $groupBy $filter") {
                                fromHours.series.map { it.dims } shouldBe fromRecords.series.map { it.dims }
                                fromHours.series.map { it.rows } shouldBe fromRecords.series.map { s -> s.rows.map { it.dropLast(1) } }
                            }
                        }
                    }
                }
            }
        }

        test("whole hours are read from the rollup") {
            store.insert(listOf(rec(0, "a", 1.0)))
            Pg.truncate("records")
            q("1h", QueryMeasure("temp", "avg")).cells() shouldBe listOf(listOf(listOf("2026-10-27T10:00:00Z", "1.0")))
        }

        test("parallel batches over the same hours in opposite order lose nothing") {
            // given
            val batch = (0..99).map { rec(it * 60, "d${it % 7}", 1.0) }

            // when
            coroutineScope { repeat(20) { i -> launch { store.insert(if (i % 2 == 0) batch else batch.reversed()) } } }

            // then
            q("1d", QueryMeasure("temp", "count")).cells() shouldBe listOf(listOf(listOf("2026-10-27T00:00:00Z", "2000")))
        }

        test("the rollup takes long dimension values and skips measures that are not numbers") {
            // given
            val long = (1..3000).joinToString("") { Random(it).nextInt().toString(36) }
            store.insert(listOf(rec(0, long, 1.0).let { it.copy(vals = it.vals + ("note" to JsonPrimitive("5"))) }))

            // when and then
            Pg.strings("SELECT measure FROM record_hours ORDER BY measure") shouldBe listOf("", "temp")
        }

        test("groupBy and filter make one series per allowed value, none gives one row") {
            // given
            store.insert(listOf(rec(0, "a", 1.0), rec(1, "a", 3.0), rec(2, "b", 10.0), rec(3, "c", 99.0)))

            // when
            val r =
                q(
                    "none",
                    QueryMeasure("temp", "avg", alias = "t"),
                    groupBy = listOf("device"),
                    filter = mapOf("device" to listOf("a", "b")),
                )

            // then
            r.series.map { it.dims } shouldBe listOf(mapOf("device" to "a"), mapOf("device" to "b"))
            r.series.first().columns shouldBe listOf("t")
            r.cells() shouldBe listOf(listOf(listOf("2.0")), listOf(listOf("10.0")))
        }

        test("auto picks the smallest bucket within maxPoints and echoes it") {
            // given
            seed()

            // when and then
            q("auto", QueryMeasure("temp")).bucket shouldBe "1m"
            q("auto", QueryMeasure("temp"), maxPoints = 10).bucket shouldBe "30m"
        }

        test("over 10 000 rows are truncated, raw or in buckets") {
            // given
            db.tx {
                exec(
                    """INSERT INTO records (org_id, dataset_id, ts, dims, vals, ident, ts_estimated)
                   SELECT 1, 't', TIMESTAMPTZ '2026-10-27T10:00:00Z' + (i || ' min')::interval, '{"device":"a"}', jsonb_build_object('temp', i), NULL, false
                   FROM generate_series(1, 10001) i""",
                )
            }

            // when
            val cut = listOf("raw", "1m").map { q(it, QueryMeasure("temp"), to = base + 10.days) }
            val whole = q("1h", QueryMeasure("temp"), to = base + 10.days)

            // then
            cut.forEach { r ->
                r.truncated shouldBe true
                r.series
                    .single()
                    .rows.size shouldBe MAX_ROWS
            }
            whole.truncated shouldBe false
        }

        test("unknown names are rejected") {
            shouldThrow<ApiException> { q("raw", QueryMeasure("pressure")) }
            shouldThrow<ApiException> { q("raw", QueryMeasure("temp"), groupBy = listOf("room")) }
            shouldThrow<ApiException> { q("1m", QueryMeasure("temp", "median")) }
        }

        test("dimension values with first and last seen, search and paging") {
            // given
            store.insert(listOf(rec(0, "alpha", 1.0), rec(300, "alpha", 1.0), rec(600, "beta", 1.0)))

            // when
            val all = store.dimensionValues(ds, "device", null, 50, 0)

            // then
            all.map { it.value } shouldBe listOf("beta", "alpha")
            all[1] shouldBe DimensionValue("alpha", "2026-10-27T10:00:00Z", "2026-10-27T10:05:00Z", 2)
            store.dimensionValues(ds, "device", "LPH", 50, 0).map { it.value } shouldBe listOf("alpha")
            store.dimensionValues(ds, "device", null, 1, 1).map { it.value } shouldBe listOf("alpha")
        }

        test("retention purge deletes only records older than retentionDays") {
            // given
            val real = Clock.System.now()
            store.insert(listOf(rec(0, "a", 1.0, ts = real - 2.days), rec(0, "a", 2.0, ts = real)))

            // when
            store.purgeRetention(listOf(ds, ds.copy(id = "other", retentionDays = null)))

            // then
            db.tx { Records.selectAll().count() } shouldBe 1L
            Pg.strings("SELECT sum(n) FROM record_hours WHERE measure = 'temp'") shouldBe listOf("1")
        }

        test("retention keeps the hour of the cutoff whole in records and rollup") {
            // given
            val cutoff = base + 90.minutes
            store.insert(listOf(rec(59 * 60, "a", 1.0), rec(61 * 60, "a", 2.0), rec(119 * 60, "a", 3.0)))

            // when
            db.tx { RecordRepository.deleteBefore("t", cutoff) }

            // then
            db.tx { Records.selectAll().count() } shouldBe 2L
            Pg.strings("SELECT n FROM record_hours WHERE measure = 'temp'") shouldBe listOf("2")
        }

        test("at_max and at_min pick by another measure, ts takes min and max") {
            // given
            store.insert(
                listOf(1.0 to 10.0, 2.0 to 30.0, 3.0 to 20.0).mapIndexed { i, (gen, temp) ->
                    Record(
                        "t",
                        base + (i * 10).seconds,
                        false,
                        mapOf("device" to "a"),
                        mapOf(
                            "gen" to JsonPrimitive(gen),
                            "temp" to JsonPrimitive(temp),
                        ),
                        null,
                    )
                },
            )

            // when and then
            q(
                "none",
                QueryMeasure("gen", "at_max", by = "temp", alias = "peakGen"),
                QueryMeasure("gen", "at_min", by = "temp", alias = "lowGen"),
                QueryMeasure("ts", "min", alias = "from"),
                QueryMeasure("ts", "max", alias = "to"),
            ).cells() shouldBe listOf(listOf(listOf("2.0", "1.0", "2026-10-27T10:00:00Z", "2026-10-27T10:00:20Z")))
            shouldThrow<ApiException> { q("none", QueryMeasure("gen", "at_max")) }
            shouldThrow<ApiException> { q("none", QueryMeasure("ts", "avg")) }
        }

        test("text and boolean default to last and ts to max, records without the grouped dimension form an empty group") {
            // given
            val mixed = ds.copy(measures = ds.measures + Measure("note", MeasureType.TEXT) + Measure("on", MeasureType.BOOLEAN))

            fun mixedRec(
                atSeconds: Int,
                dims: Map<String, String>,
                note: String,
                on: Boolean,
            ) = Record("t", base + atSeconds.seconds, false, dims, mapOf("note" to JsonPrimitive(note), "on" to JsonPrimitive(on)), null)
            store.insert(
                listOf(
                    mixedRec(0, mapOf("device" to "a"), "early", false),
                    mixedRec(10, mapOf("device" to "a"), "late", true),
                    mixedRec(20, emptyMap(), "orphan", false),
                ),
            )
            val measures = listOf(QueryMeasure("note"), QueryMeasure("on"), QueryMeasure("ts"))

            // when
            val grouped =
                store.query(
                    Query("t", measures, groupBy = listOf("device"), from = base.toString(), to = now.toString(), bucket = "none"),
                    mixed,
                    now,
                )

            // then
            grouped.series.map { it.dims } shouldBe listOf(mapOf("device" to "a"), mapOf("device" to ""))
            grouped.series.first().columns shouldBe listOf("note", "on", "ts")
            grouped.cells() shouldBe
                listOf(
                    listOf(listOf("late", "true", "2026-10-27T10:00:10Z")),
                    listOf(listOf("orphan", "false", "2026-10-27T10:00:20Z")),
                )
            store
                .query(Query("t", measures.take(2), from = base.toString(), to = now.toString(), bucket = "raw"), mixed, now)
                .cells() shouldBe
                listOf(
                    listOf(
                        listOf("2026-10-27T10:00:00Z", "early", "false"),
                        listOf("2026-10-27T10:00:10Z", "late", "true"),
                        listOf("2026-10-27T10:00:20Z", "orphan", "false"),
                    ),
                )
        }

        test("auto falls back to daily buckets when even those exceed maxPoints") {
            store
                .query(
                    Query("t", listOf(QueryMeasure("temp")), from = (now - 3.days).toString(), to = now.toString(), maxPoints = 1),
                    ds,
                    now,
                ).bucket shouldBe "1d"
        }

        test("dimension values ignore a blank search and refuse unknown dimensions") {
            // given
            store.insert(listOf(rec(0, "alpha", 1.0)))

            // when and then
            store.dimensionValues(ds, "device", " ", 50, 0).map { it.value } shouldBe listOf("alpha")
            shouldThrow<ApiException> { store.dimensionValues(ds, "room", null, 50, 0) }.message shouldBe "Unknown dimension 'room'"
        }

        test("the repository refuses measures and aggregations that skipped validation") {
            suspend fun unvalidated(m: QueryMeasure) =
                shouldThrow<IllegalStateException> {
                    db.tx {
                        RecordRepository.query(
                            ds,
                            Query("t", listOf(m)),
                            base,
                            now,
                            raw = false,
                            bucketSeconds = null,
                            limit = MAX_ROWS,
                        )
                    }
                }.message
            unvalidated(QueryMeasure("temp", "median")) shouldBe "Unvalidated aggregation 'median'"
            unvalidated(QueryMeasure("pressure", "avg")) shouldBe "Unvalidated measure 'pressure'"
            unvalidated(QueryMeasure("temp", "at_max")) shouldBe "Unvalidated 'by' of 'temp'"
        }

        test("calculated measure works raw and bucketed, division by zero is null") {
            // given
            store.insert(
                listOf(10.0 to 2.0, 9.0 to 0.0).mapIndexed { i, (temp, gen) ->
                    Record(
                        "t",
                        base + (i * 10).seconds,
                        false,
                        mapOf("device" to "a"),
                        mapOf(
                            "gen" to JsonPrimitive(gen),
                            "temp" to JsonPrimitive(temp),
                        ),
                        null,
                    )
                },
            )

            // when
            val raw = q("raw", QueryMeasure("ratio"))

            // then
            raw.series
                .single()
                .rows
                .map { it[1].toString() } shouldBe listOf("5.0", "null")
            q("1h", QueryMeasure("ratio", "max")).cells() shouldBe listOf(listOf(listOf("2026-10-27T10:00:00Z", "5.0")))
        }
    })
