package com.anjo.statisticservice.di

import com.anjo.statisticservice.db.Db
import com.anjo.statisticservice.model.AppConfig
import com.anjo.statisticservice.model.JetStreamConfig
import com.anjo.statisticservice.model.KafkaConfig
import com.anjo.statisticservice.model.dto.AuthConfig
import com.anjo.statisticservice.model.dto.OidcInfo
import com.anjo.statisticservice.model.dto.PubSubInfo
import com.anjo.statisticservice.service.AuthService
import com.anjo.statisticservice.service.DefinitionService
import com.anjo.statisticservice.service.IngestService
import com.anjo.statisticservice.service.Oidc
import com.anjo.statisticservice.service.RecordService
import com.anjo.statisticservice.service.SourceStatusService
import com.anjo.statisticservice.service.UserService
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.plugins.di.dependencies

private val logger = KotlinLogging.logger {}

fun Application.configureDI(config: AppConfig) {
    val db = Db(config.db.url, config.db.user, config.db.password)
    monitor.subscribe(ApplicationStopped) { db.close() }
    val pubsub =
        when (val broker = config.broker) {
            is KafkaConfig -> PubSubInfo("kafka", broker.topic)
            is JetStreamConfig -> PubSubInfo("jetstream", broker.subjectPrefix)
            null -> null
        }
    val oidcInfo = config.oidc?.let { OidcInfo(it.issuer, it.clientId) }
    if (config.localUser != null) logger.warn { "Local profile: every request is signed in as ${config.localUser.name}" }
    val status = SourceStatusService()
    val definitions = DefinitionService(db, status)
    val records = RecordService(db)
    dependencies {
        provide { db }
        provide { AuthService(config.oidc?.let(::Oidc), config.localUser) }
        provide { AuthConfig(oidcInfo, pubsub) }
        provide { UserService(db) }
        provide { definitions }
        provide { records }
        provide { status }
        provide { IngestService(definitions, records, status) }
    }
}
