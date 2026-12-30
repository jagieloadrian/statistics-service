package com.anjo.statisticservice.controller

import com.anjo.statisticservice.db.Db
import com.anjo.statisticservice.model.dto.AuthConfig
import com.anjo.statisticservice.service.AuthService
import com.anjo.statisticservice.service.DefinitionService
import com.anjo.statisticservice.service.IngestService
import com.anjo.statisticservice.service.RecordService
import com.anjo.statisticservice.service.SourceStatusService
import com.anjo.statisticservice.service.UserService
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.plugins.di.dependencies
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlin.time.Duration.Companion.seconds

const val API_V2 = "/api/v2"
const val API_V3 = "/api/v3"
private const val USER_AUTH = "user"
private const val INGEST_REQUESTS_PER_SECOND = 50

fun Application.configureRouting() {
    val db: Db by dependencies
    val auth: AuthService by dependencies
    val authConfig: AuthConfig by dependencies
    val users: UserService by dependencies
    val definitions: DefinitionService by dependencies
    val records: RecordService by dependencies
    val ingest: IngestService by dependencies
    val status: SourceStatusService by dependencies
    install(RateLimit) {
        register(INGEST) {
            rateLimiter(limit = INGEST_REQUESTS_PER_SECOND, refillPeriod = 1.seconds)
            requestKey { call -> call.parameters["sourceId"].orEmpty() }
        }
    }
    install(Authentication) {
        val local = auth.localPrincipal
        if (local == null) {
            bearer(USER_AUTH) { authenticate { auth.principal(it.token) } }
        } else {
            provider(USER_AUTH) { authenticate { it.principal(local) } }
        }
    }
    routing {
        healthRoutes(db)
        swaggerEndpoint()
        ingestRoutes(ingest)
        route(API_V3) {
            authConfigRoute(authConfig)
            authenticate(USER_AUTH) {
                accountRoutes(users)
                datasetRoutes(definitions, records)
                sourceRoutes(definitions, ingest, status)
                dashboardRoutes(definitions)
                bundleRoutes(definitions)
                queryRoutes(definitions, records)
            }
        }
    }
}
