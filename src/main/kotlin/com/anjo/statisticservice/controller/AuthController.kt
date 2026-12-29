package com.anjo.statisticservice.controller

import com.anjo.statisticservice.model.Prefs
import com.anjo.statisticservice.model.dto.AuthConfig
import com.anjo.statisticservice.service.UserService
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.openapi.describe
import io.ktor.server.routing.put

fun Route.authConfigRoute(config: AuthConfig) {
    get("/auth/config") { call.respond(config) }
        .describe { summary = "Sign-in provider (issuer, client id, scope) and pub/sub broker; no provider means the local profile" }
}

fun Route.accountRoutes(users: UserService) {
    get("/me") { call.respond(users.user(call.user())) }
        .describe { summary = "Current user from the token, with preferences" }
    put("/me/prefs") { call.respond(users.setPrefs(call.user(), call.receive<Prefs>())) }
        .describe { summary = "Save own preferences (time zone, units, theme, accent colour, home dashboard, favourites)" }
}
