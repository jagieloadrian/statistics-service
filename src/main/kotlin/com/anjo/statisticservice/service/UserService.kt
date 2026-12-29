package com.anjo.statisticservice.service

import com.anjo.statisticservice.db.Db
import com.anjo.statisticservice.model.Prefs
import com.anjo.statisticservice.model.User
import com.anjo.statisticservice.model.UserPrincipal
import com.anjo.statisticservice.repository.UserPrefsRepository

class UserService(
    private val db: Db,
) {
    suspend fun user(principal: UserPrincipal): User = principal.toUser(db.tx { UserPrefsRepository.find(principal.sub) } ?: Prefs())

    suspend fun setPrefs(
        principal: UserPrincipal,
        prefs: Prefs,
    ): User {
        db.tx { UserPrefsRepository.upsert(principal.sub, prefs) }
        return principal.toUser(prefs)
    }

    private fun UserPrincipal.toUser(prefs: Prefs) = User(sub, email, name, role, teams, prefs)
}
