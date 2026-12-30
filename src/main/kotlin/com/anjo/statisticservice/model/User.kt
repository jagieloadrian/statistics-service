package com.anjo.statisticservice.model

import kotlinx.serialization.Serializable

const val ADMIN = "admin"
const val EDITOR = "editor"
const val VIEWER = "viewer"
const val TEAM_PREFIX = "statistics-team-"
private const val GROUP_PREFIX = "statistics-"
private val ROLES_BY_RANK = listOf(ADMIN, EDITOR, VIEWER)

@Serializable
data class Prefs(
    val timeZone: String? = null,
    val units: String = "metric",
    val theme: String = "system",
    val accent: String = "teal",
    val language: String = "system",
    val homeDashboard: String? = null,
    val favourites: List<String> = emptyList(),
)

@Serializable
data class User(
    val sub: String,
    val email: String?,
    val name: String,
    val role: String,
    val teams: List<String>,
    val prefs: Prefs,
)

data class UserPrincipal(
    val sub: String,
    val role: String,
    val teams: List<String> = emptyList(),
    val name: String = sub,
    val email: String? = null,
)

fun roleOf(groups: Collection<String>): String? = ROLES_BY_RANK.firstOrNull { GROUP_PREFIX + it in groups }

fun teamsOf(groups: Collection<String>): List<String> = groups.filter { it.startsWith(TEAM_PREFIX) }.distinct().sorted()
