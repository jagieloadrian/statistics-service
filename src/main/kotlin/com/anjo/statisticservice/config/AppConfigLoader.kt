package com.anjo.statisticservice.config

import com.anjo.statisticservice.model.AppConfig
import com.anjo.statisticservice.model.BrokerConfig
import io.ktor.server.config.ApplicationConfig

fun ApplicationConfig.toAppConfig(): AppConfig {
    val problems = mutableListOf<String>()
    val db = dbConfig(problems)
    val oidc = oidcConfig(problems)
    val localUser = localUser(problems)
    if (oidc != null && localUser != null) problems += "ktor.auth.localUser replaces OIDC, remove one of them"
    if (oidc == null && localUser == null) problems += "OIDC_ISSUER and OIDC_CLIENT_ID are required"

    val config =
        AppConfig(
            db = db,
            oidc = oidc,
            localUser = localUser,
            corsHosts = csv("ktor.cors.hosts"),
            trustProxy = flag("ktor.deployment.trustProxy", "TRUST_PROXY", default = false, problems),
            broker = brokerConfig(problems),
        )
    check(problems.isEmpty()) { "Invalid configuration: ${problems.joinToString("; ")}" }
    return config
}

internal fun ApplicationConfig.setting(key: String) = propertyOrNull(key)?.getString().orEmpty()

internal fun ApplicationConfig.csv(key: String) = setting(key).split(',').map(String::trim).filter(String::isNotEmpty)

private fun ApplicationConfig.flag(
    key: String,
    envName: String,
    default: Boolean,
    problems: MutableList<String>,
): Boolean =
    when (setting(key).ifBlank { default.toString() }) {
        "true" -> true
        "false" -> false
        else -> default.also { problems += "$envName must be true or false" }
    }

private fun ApplicationConfig.brokerConfig(problems: MutableList<String>): BrokerConfig? =
    when (val type = setting("ktor.broker.type").trim().ifBlank { "none" }) {
        "none" -> null
        "kafka" -> kafkaConfig(problems)
        "jetstream" -> jetStreamConfig(problems)
        else -> null.also { problems += "BROKER must be none, kafka or jetstream, not '$type'" }
    }
