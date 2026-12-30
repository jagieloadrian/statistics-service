package com.anjo.statisticservice.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class OidcDiscovery(
    val issuer: String,
    @SerialName("jwks_uri") val jwksUri: String,
)
