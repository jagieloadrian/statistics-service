package com.anjo.statisticservice.model

const val SERVICE_NAME = "statistics-service"

data class AppConfig(
    val db: DbConfig,
    val oidc: OidcConfig?,
    val localUser: LocalUser?,
    val corsHosts: List<String>,
    val trustProxy: Boolean,
    val broker: BrokerConfig?,
)
