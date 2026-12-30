package com.anjo.statisticservice.validation

import com.anjo.statisticservice.model.BUCKETS
import com.anjo.statisticservice.model.Dashboard
import com.anjo.statisticservice.model.Dataset
import com.anjo.statisticservice.model.MAX_RAW_ROWS
import com.anjo.statisticservice.model.Prefs
import com.anjo.statisticservice.model.Query
import com.anjo.statisticservice.model.Source
import com.anjo.statisticservice.model.TEAM_PREFIX
import com.anjo.statisticservice.model.dto.Shares
import com.anjo.statisticservice.service.timeRange
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.requestvalidation.RequestValidation
import io.ktor.server.plugins.requestvalidation.ValidationResult
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

private val TEAM_GROUP = Regex("$TEAM_PREFIX[a-z0-9-]{1,63}")
private val UNITS = setOf("metric", "imperial")
private val THEMES = setOf("system", "light", "dark")
private val LANGUAGES = setOf("system", "pl", "en")

private val ACCENTS =
    setOf(
        "red",
        "deep-orange",
        "orange",
        "amber",
        "yellow",
        "lime",
        "light-green",
        "green",
        "teal",
        "cyan",
        "light-blue",
        "blue",
        "indigo",
        "deep-purple",
        "purple",
        "pink",
        "brown",
        "blue-grey",
    )
private const val MAX_ID_LENGTH = 63
private const val MAX_FAVOURITES = 200
private const val MAX_SHARES = 50

fun Application.configureRequestValidation() {
    install(RequestValidation) {
        validate<Prefs> { it.violations().toValidationResult() }
        validate<Shares> { it.violations().toValidationResult() }
        validate<Query> { it.violations().toValidationResult() }
        validate<Dataset> { datasetViolations(it).toValidationResult() }
        validate<Source> { sourceViolations(it).toValidationResult() }
        validate<Dashboard> { dashboardViolations(it).toValidationResult() }
    }
}

private fun Prefs.violations() =
    violations {
        ensure(units in UNITS) { "units: ${UNITS.joinToString(" | ")}" }
        ensure(theme in THEMES) { "theme: ${THEMES.joinToString(" | ")}" }
        ensure(language in LANGUAGES) { "language: ${LANGUAGES.joinToString(" | ")}" }
        ensure(accent in ACCENTS) { "accent: ${ACCENTS.joinToString(" | ")}" }
        ensure(timeZone == null || runCatching { TimeZone.of(timeZone) }.isSuccess) { "timeZone: unknown zone '$timeZone'" }
        ensure(homeDashboard == null || homeDashboard.length <= MAX_ID_LENGTH) { "homeDashboard: at most $MAX_ID_LENGTH characters" }
        ensure(favourites.size <= MAX_FAVOURITES) { "favourites: at most $MAX_FAVOURITES" }
        ensure(favourites.all { it.length <= MAX_ID_LENGTH }) { "favourites: ids of at most $MAX_ID_LENGTH characters" }
    }

private fun Shares.violations() =
    violations {
        ensure(groups.all(TEAM_GROUP::matches)) { "groups: only $TEAM_PREFIX<name> groups" }
        ensure(groups.size <= MAX_SHARES) { "groups: at most $MAX_SHARES" }
    }

private fun Query.violations() =
    violations {
        ensure(dataset.isNotBlank()) { "dataset: required" }
        ensure(measures.isNotEmpty()) { "measures: at least one is required" }
        ensure(bucket in BUCKETS) { "bucket: ${BUCKETS.joinToString(" | ")}" }
        ensure(maxPoints in 1..MAX_RAW_ROWS) { "maxPoints: 1..$MAX_RAW_ROWS" }
        val range = runCatching { timeRange(Clock.System.now()) }.getOrNull()
        if (range == null) {
            add("from/to must be ISO-8601 instants, range.last an ISO-8601 duration")
        } else {
            ensure(range.to > range.from) { "'to' must be after 'from'" }
        }
    }

private fun List<String>.toValidationResult(): ValidationResult = if (isEmpty()) ValidationResult.Valid else ValidationResult.Invalid(this)
