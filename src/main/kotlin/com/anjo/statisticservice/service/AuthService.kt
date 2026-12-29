package com.anjo.statisticservice.service

import com.anjo.statisticservice.exception.forbidden
import com.anjo.statisticservice.model.LocalUser
import com.anjo.statisticservice.model.UserPrincipal
import com.anjo.statisticservice.model.roleOf
import com.anjo.statisticservice.model.teamsOf

class AuthService(
    private val oidc: Oidc?,
    localUser: LocalUser?,
) {
    val localPrincipal: UserPrincipal? = localUser?.let { principal(sub = it.name, it.name, email = null, it.groups) }

    suspend fun principal(token: String): UserPrincipal? {
        val claims = oidc?.verify(token) ?: return null
        val name = claims.getClaim("name").asString() ?: claims.getClaim("preferred_username").asString()
        return principal(
            sub = claims.subject,
            name = name ?: claims.subject,
            email = claims.getClaim("email").asString(),
            groups = claims.getClaim("groups").asList(String::class.java).orEmpty(),
        )
    }

    private fun principal(
        sub: String,
        name: String,
        email: String?,
        groups: List<String>,
    ): UserPrincipal {
        val role = roleOf(groups) ?: throw forbidden("Your account has no Statistics role")
        return UserPrincipal(sub, role, teamsOf(groups), name, email)
    }
}
