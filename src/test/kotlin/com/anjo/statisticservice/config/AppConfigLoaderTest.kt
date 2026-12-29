package com.anjo.statisticservice.config

import com.anjo.statisticservice.model.DbConfig
import com.anjo.statisticservice.model.LocalUser
import com.anjo.statisticservice.model.OidcConfig
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.server.config.MapApplicationConfig

class AppConfigLoaderTest :
    FunSpec({
        val db = arrayOf("ktor.db.url" to "jdbc:postgresql://db/stats", "ktor.db.user" to "stats")

        fun load(vararg settings: Pair<String, String>) = MapApplicationConfig(*db, *settings).toAppConfig()

        fun problems(vararg settings: Pair<String, String>) =
            shouldThrow<IllegalStateException> { MapApplicationConfig(*settings).toAppConfig() }.message.orEmpty()

        val oidc = arrayOf("ktor.auth.oidc.issuer" to "https://id.example.com/o/statistics/", "ktor.auth.oidc.clientId" to "statistics")

        test("database and provider settings are enough, CORS and proxy trust stay off") {
            // when
            val config = load(*oidc)

            // then
            config.db shouldBe DbConfig("jdbc:postgresql://db/stats", "stats", "")
            config.oidc shouldBe OidcConfig("https://id.example.com/o/statistics/", "statistics")
            config.localUser shouldBe null
            config.corsHosts shouldBe emptyList()
            config.trustProxy shouldBe false
        }

        test("CORS hosts and local groups are trimmed") {
            load(*oidc, "ktor.cors.hosts" to " ui.example.com, ,localhost:3000 ").corsHosts shouldBe
                listOf("ui.example.com", "localhost:3000")
            load("ktor.auth.localUser.name" to "me", "ktor.auth.localUser.groups" to "statistics-viewer, x").localUser shouldBe
                LocalUser("me", listOf("statistics-viewer", "x"))
        }

        test("without a provider the service refuses to start, a local user is the only replacement") {
            problems(*db) shouldContain "OIDC_ISSUER and OIDC_CLIENT_ID are required"
            problems(*db, *oidc, "ktor.auth.localUser.name" to "me", "ktor.auth.localUser.groups" to "statistics-admin") shouldContain
                "ktor.auth.localUser replaces OIDC, remove one of them"
            problems(*db, "ktor.auth.localUser.name" to "me", "ktor.auth.localUser.groups" to "family") shouldContain
                "ktor.auth.localUser.groups needs a statistics role group"
        }

        test("all problems are reported together") {
            // when
            val message =
                problems(
                    "ktor.db.url" to "jdbc:mysql://db/stats",
                    "ktor.db.user" to " ",
                    "ktor.auth.oidc.issuer" to "https://id.example.com",
                    "ktor.deployment.trustProxy" to "1",
                )

            // then
            message shouldContain "DB_URL must be a jdbc:postgresql:// URL"
            message shouldContain "DB_USER is required"
            message shouldContain "OIDC_ISSUER and OIDC_CLIENT_ID must be set together"
            message shouldContain "TRUST_PROXY must be true or false"
            problems(*db, "ktor.auth.oidc.clientId" to "stats") shouldContain "OIDC_ISSUER and OIDC_CLIENT_ID must be set together"
        }

        test("the issuer must be an absolute http(s) URL with a host") {
            listOf("ftp://id.example.com", "id.example.com/realm", "http://bad host", "https:///realm", "mailto:a@b.c").forEach { issuer ->
                withClue(issuer) {
                    problems(*db, "ktor.auth.oidc.issuer" to issuer, "ktor.auth.oidc.clientId" to "stats") shouldContain
                        "OIDC_ISSUER must be an absolute http(s) URL"
                }
            }
        }
    })
