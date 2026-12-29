package com.anjo.statisticservice.repository

import com.anjo.statisticservice.db.Db
import com.anjo.statisticservice.db.DimText
import com.anjo.statisticservice.db.ILike
import com.anjo.statisticservice.db.RecordHours
import com.anjo.statisticservice.db.RecordParts
import com.anjo.statisticservice.db.Records
import com.anjo.statisticservice.db.Sql
import com.anjo.statisticservice.model.Dataset
import com.anjo.statisticservice.model.HOURLY_AGGREGATIONS
import com.anjo.statisticservice.model.MeasureType
import com.anjo.statisticservice.model.Query
import com.anjo.statisticservice.model.QueryMeasure
import com.anjo.statisticservice.model.Record
import com.anjo.statisticservice.model.TIMESTAMP_FIELD
import com.anjo.statisticservice.model.dto.DimensionValue
import com.anjo.statisticservice.model.measureType
import com.anjo.statisticservice.model.numberMeasures
import com.anjo.statisticservice.service.mapping.Expr
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.core.min
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.json.contains
import java.sql.Timestamp
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.time.toKotlinInstant

private const val SECONDS_PER_HOUR = 3600L
private const val ANY_MEASURE = ""
private const val INSERT =
    """WITH added AS (
           INSERT INTO records (org_id, dataset_id, ts, dims, vals, ident, ts_estimated)
           SELECT org_id, dataset_id, ts, dims, vals, ident, ts_estimated FROM jsonb_populate_recordset(NULL::records, ?::jsonb)
           ON CONFLICT DO NOTHING RETURNING 1
       ) SELECT count(*) FROM added"""

object RecordRepository {
    fun insert(records: List<Record>): Int =
        TransactionManager.current().exec(INSERT, listOf(TextColumnType() to rows(records)), StatementType.SELECT) {
            it.next()
            it.getInt(1)
        } ?: 0

    fun deleteDataset(datasetId: String) {
        Records.deleteWhere { of(datasetId) }
        RecordHours.deleteWhere { (orgId eq Db.ORG) and (RecordHours.datasetId eq datasetId) }
    }

    fun deleteBefore(
        datasetId: String,
        cutoff: Instant,
    ) {
        val hour = cutoff.startOfHour()
        Records.deleteWhere { of(datasetId) and (ts less hour) }
        RecordHours.deleteWhere { (orgId eq Db.ORG) and (RecordHours.datasetId eq datasetId) and (ts less hour) }
    }

    fun dimensionValues(
        datasetId: String,
        dim: String,
        search: String?,
        limit: Int,
        offset: Int,
    ): List<DimensionValue> {
        val value = DimText(dim)
        val first = Records.ts.min()
        val last = Records.ts.max()
        val count = Records.ts.count()
        return Records
            .select(value, first, last, count)
            .where { of(datasetId) and value.isNotNull() }
            .apply { if (!search.isNullOrBlank()) andWhere { ILike(value, "%$search%") } }
            .groupBy(value)
            .orderBy(last, SortOrder.DESC)
            .limit(limit)
            .offset(offset.toLong())
            .mapNotNull { row -> row[value]?.let { DimensionValue(it, iso(row[first]), iso(row[last]), row[count]) } }
    }

    fun query(
        ds: Dataset,
        q: Query,
        from: Instant,
        to: Instant,
        raw: Boolean,
        bucketSeconds: Long?,
        limit: Int?,
    ): List<List<JsonElement>> {
        val hourly = !raw && bucketSeconds != null && bucketSeconds % SECONDS_PER_HOUR == 0L && q.measures.all { isInHours(ds, it) }
        val source = if (hourly) RecordParts else Records
        val dims = if (hourly) RecordParts.dims else Records.dims
        val time =
            when {
                raw -> Records.ts
                bucketSeconds != null -> Sql("date_bin('$bucketSeconds seconds'::interval, ts, TIMESTAMPTZ '1970-01-01 00:00:00+00')")
                else -> null
            }
        val timeColumn = listOfNotNull(time)
        val groups = q.groupBy.map { DimText(it, dims) }
        val select = timeColumn + groups + q.measures.map { Sql(if (hourly) hourlySql(it) else measureSql(it, ds, raw)) }
        val query =
            source
                .select(select)
                .where {
                    if (hourly) {
                        partsOf(ds.id, from, to) and (RecordParts.measure inList q.measures.map { it.field } + ANY_MEASURE)
                    } else {
                        of(ds.id) and (Records.ts greaterEq from) and (Records.ts less to)
                    }
                }
        q.filter.forEach { (dim, values) -> query.andWhere { isAnyOf(dims, dim, values) } }
        if (!raw && (timeColumn + groups).isNotEmpty()) query.groupBy(*(timeColumn + groups).toTypedArray())
        query.orderBy(*(groups + timeColumn).map { it to SortOrder.ASC }.toTypedArray())
        limit?.let(query::limit)
        return query.map { row -> select.map { json(row[it]) } }
    }

    private fun isAnyOf(
        dims: Column<Map<String, String>>,
        dim: String,
        values: List<String>,
    ): Op<Boolean> = values.map<String, Op<Boolean>> { dims.contains(mapOf(dim to it)) }.reduceOrNull { a, b -> a or b } ?: Op.FALSE

    private fun isInHours(
        ds: Dataset,
        m: QueryMeasure,
    ) = m.field != TIMESTAMP_FIELD &&
        m.field !in ds.calculated &&
        ds.measureType(m.field) == MeasureType.NUMBER &&
        (m.agg == null || m.agg in HOURLY_AGGREGATIONS)

    private fun partsOf(
        datasetId: String,
        from: Instant,
        to: Instant,
    ): Op<Boolean> {
        val start = from.startOfHour()
        val firstHour = minOf(if (start == from) from else start + 1.hours, to)
        val end = maxOf(to.startOfHour(), firstHour)
        val wholeHours = (RecordParts.hourly eq true) and (RecordParts.ts greaterEq firstHour) and (RecordParts.ts less end)
        val before = (RecordParts.ts greaterEq from) and (RecordParts.ts less firstHour)
        val after = (RecordParts.ts greaterEq end) and (RecordParts.ts less to)
        return (RecordParts.orgId eq Db.ORG) and (RecordParts.datasetId eq datasetId) and
            (wholeHours or ((RecordParts.hourly eq false) and (before or after)))
    }

    private fun hourlySql(m: QueryMeasure): String {
        val own = "FILTER (WHERE measure = '${m.field}')"
        return when (val agg = m.agg ?: defaultAggregation(MeasureType.NUMBER)) {
            "count" -> "coalesce(sum(n) $own, 0)::bigint"
            "sum" -> "sum(total) $own"
            "avg" -> "sum(total) $own / sum(n) $own"
            "min" -> "min(low) $own"
            "max" -> "max(high) $own"
            "first" -> "CASE WHEN min(first_ts) $own = min(first_ts) THEN (array_agg(first_value ORDER BY first_ts) $own)[1] END"
            "last" -> "CASE WHEN max(last_ts) $own = max(last_ts) THEN (array_agg(last_value ORDER BY last_ts DESC) $own)[1] END"
            else -> error("Unvalidated aggregation '$agg'")
        }
    }

    private fun measureSql(
        m: QueryMeasure,
        ds: Dataset,
        raw: Boolean,
    ): String {
        val (x, type) = field(ds, m.field)
        if (raw) return x
        return when (val agg = m.agg ?: defaultAggregation(type)) {
            "count" -> "count($x)"
            "sum", "avg", "min", "max" -> "$agg($x)"
            "first" -> "(array_agg($x ORDER BY ts))[1]"
            "last" -> "(array_agg($x ORDER BY ts DESC))[1]"
            "at_max" -> "(array_agg($x ORDER BY ${rankedBy(ds, m)} DESC NULLS LAST))[1]"
            "at_min" -> "(array_agg($x ORDER BY ${rankedBy(ds, m)} ASC NULLS LAST))[1]"
            else -> error("Unvalidated aggregation '$agg'")
        }
    }

    private fun defaultAggregation(type: MeasureType?) =
        when (type) {
            null -> "max"
            MeasureType.NUMBER -> "avg"
            else -> "last"
        }

    private fun rankedBy(
        ds: Dataset,
        m: QueryMeasure,
    ): String = field(ds, checkNotNull(m.by) { "Unvalidated 'by' of '${m.field}'" }).first

    private fun field(
        ds: Dataset,
        name: String,
    ): Pair<String, MeasureType?> {
        if (name == TIMESTAMP_FIELD) return TIMESTAMP_FIELD to null
        ds.calculated[name]?.let { return Expr.toSql(it, ds.numberMeasures()) to MeasureType.NUMBER }
        return when (checkNotNull(ds.measureType(name)) { "Unvalidated measure '$name'" }) {
            MeasureType.NUMBER -> "(vals->>'$name')::float8" to MeasureType.NUMBER
            MeasureType.BOOLEAN -> "(vals->>'$name')::boolean" to MeasureType.BOOLEAN
            MeasureType.TEXT -> "(vals->>'$name')" to MeasureType.TEXT
        }
    }

    private fun of(datasetId: String) = (Records.orgId eq Db.ORG) and (Records.datasetId eq datasetId)

    private fun rows(records: List<Record>): String =
        buildJsonArray {
            records.forEach { r ->
                addJsonObject {
                    put("org_id", Db.ORG)
                    put("dataset_id", r.datasetId)
                    put("ts", r.ts.toString())
                    put("dims", JsonObject(r.dims.mapValues { JsonPrimitive(it.value) }))
                    put("vals", JsonObject(r.vals))
                    put("ident", r.ident)
                    put("ts_estimated", r.tsEstimated)
                }
            }
        }.toString()

    private fun Instant.startOfHour() = Instant.fromEpochSeconds(epochSeconds - epochSeconds.mod(SECONDS_PER_HOUR))

    private fun json(value: Any?): JsonElement =
        when (value) {
            null -> JsonNull
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            else -> JsonPrimitive(iso(value))
        }

    private fun iso(value: Any?): String =
        when (value) {
            is Timestamp -> value.toInstant().toKotlinInstant().toString()
            else -> value.toString()
        }
}
