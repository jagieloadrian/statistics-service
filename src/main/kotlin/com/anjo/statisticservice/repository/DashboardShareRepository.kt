package com.anjo.statisticservice.repository

import com.anjo.statisticservice.db.DashboardShares
import com.anjo.statisticservice.db.Db
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select

object DashboardShareRepository {
    fun groups(dashboardId: String): List<String> =
        DashboardShares
            .select(DashboardShares.groupName)
            .where { of(dashboardId) }
            .orderBy(DashboardShares.groupName)
            .map { it[DashboardShares.groupName] }

    fun replace(
        dashboardId: String,
        groups: List<String>,
    ) {
        delete(dashboardId)
        DashboardShares.batchInsert(groups.distinct()) { group ->
            this[DashboardShares.orgId] = Db.ORG
            this[DashboardShares.dashboardId] = dashboardId
            this[DashboardShares.groupName] = group
        }
    }

    fun delete(dashboardId: String) {
        DashboardShares.deleteWhere { of(dashboardId) }
    }

    private fun of(dashboardId: String) = (DashboardShares.orgId eq Db.ORG) and (DashboardShares.dashboardId eq dashboardId)
}
