package com.anjo.statisticservice.db

import com.anjo.statisticservice.model.Prefs
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.datetime.timestamp
import org.jetbrains.exposed.v1.json.jsonb

private val prefsJson =
    Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

object UserPrefs : Table("user_prefs") {
    val orgId = short("org_id")
    val sub = text("sub")
    val prefs = jsonb("prefs", prefsJson, Prefs.serializer())
    override val primaryKey = PrimaryKey(orgId, sub)
}

object Definitions : Table("definitions") {
    val orgId = short("org_id")
    val kind = text("kind")
    val id = text("id")
    val body = jsonb<String>("body", { it }, { it })
    val ownerSub = text("owner_sub").nullable()
    val updatedAt = timestamp("updated_at")
    override val primaryKey = PrimaryKey(orgId, kind, id)
}

object DashboardShares : Table("dashboard_group_shares") {
    val orgId = short("org_id")
    val dashboardId = text("dashboard_id")
    val groupName = text("group_name")
    override val primaryKey = PrimaryKey(orgId, dashboardId, groupName)
}

object SourceCredentials : Table("source_credentials") {
    val orgId = short("org_id")
    val sourceId = text("source_id")
    val tokenHash = binary("token_hash")
    val createdAt = timestamp("created_at")
    override val primaryKey = PrimaryKey(orgId, sourceId)
}

object Records : Table("records") {
    val orgId = short("org_id")
    val datasetId = text("dataset_id")
    val ts = timestamp("ts")
    val dims = jsonb<Map<String, String>>("dims", Json)
}

object RecordHours : Table("record_hours") {
    val orgId = short("org_id")
    val datasetId = text("dataset_id")
    val ts = timestamp("ts")
}

object RecordParts : Table("record_parts") {
    val hourly = bool("hourly")
    val orgId = short("org_id")
    val datasetId = text("dataset_id")
    val ts = timestamp("ts")
    val dims = jsonb<Map<String, String>>("dims", Json)
    val measure = text("measure")
}
