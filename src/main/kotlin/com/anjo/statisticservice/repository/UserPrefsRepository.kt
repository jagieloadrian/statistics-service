package com.anjo.statisticservice.repository

import com.anjo.statisticservice.db.Db
import com.anjo.statisticservice.db.UserPrefs
import com.anjo.statisticservice.model.Prefs
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.upsert

object UserPrefsRepository {
    fun find(sub: String): Prefs? =
        UserPrefs
            .select(UserPrefs.prefs)
            .where { (UserPrefs.orgId eq Db.ORG) and (UserPrefs.sub eq sub) }
            .singleOrNull()
            ?.get(UserPrefs.prefs)

    fun upsert(
        sub: String,
        prefs: Prefs,
    ) {
        UserPrefs.upsert {
            it[orgId] = Db.ORG
            it[this.sub] = sub
            it[this.prefs] = prefs
        }
    }
}
