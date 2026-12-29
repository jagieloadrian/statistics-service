package com.anjo.statisticservice.model.dto

import kotlinx.serialization.Serializable

@Serializable
data class AuthConfig(
    val oidc: OidcInfo?,
    val pubsub: PubSubInfo? = null,
)

@Serializable
data class OidcInfo(
    val issuer: String,
    val clientId: String,
    val scope: String = "openid email profile",
)

@Serializable
data class PubSubInfo(
    val broker: String,
    val address: String,
)
