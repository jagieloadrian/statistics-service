package com.anjo.statisticservice.config

import com.anjo.statisticservice.model.LocalUser
import com.anjo.statisticservice.model.OidcConfig
import com.anjo.statisticservice.model.roleOf
import io.ktor.server.config.ApplicationConfig
import java.net.URI

private val HTTP_SCHEMES = setOf("http", "https")

internal fun ApplicationConfig.oidcConfig(problems: MutableList<String>): OidcConfig? {
    val issuer = setting("ktor.auth.oidc.issuer")
    val clientId = setting("ktor.auth.oidc.clientId")
    return when {
        issuer.isBlank() && clientId.isBlank() -> null
        issuer.isBlank() || clientId.isBlank() -> null.also { problems += "OIDC_ISSUER and OIDC_CLIENT_ID must be set together" }
        !issuer.isHttpUrl() -> null.also { problems += "OIDC_ISSUER must be an absolute http(s) URL" }
        else -> OidcConfig(issuer, clientId)
    }
}

internal fun ApplicationConfig.localUser(problems: MutableList<String>): LocalUser? {
    val name = setting("ktor.auth.localUser.name")
    if (name.isBlank()) return null
    val groups = csv("ktor.auth.localUser.groups")
    if (roleOf(groups) == null) problems += "ktor.auth.localUser.groups needs a statistics role group"
    return LocalUser(name, groups)
}

private fun String.isHttpUrl(): Boolean =
    runCatching { URI(this) }.getOrNull()?.let { it.isAbsolute && it.scheme in HTTP_SCHEMES && !it.host.isNullOrBlank() } == true
