package com.anjo.statisticservice.db

import com.anjo.statisticservice.testutils.Pg
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import org.flywaydb.core.Flyway

private const val SCHEMA = "migration_test"

class AccountMigrationTest :
    FunSpec({
        fun flyway(target: String) =
            Flyway
                .configure()
                .dataSource(Pg.container.jdbcUrl, Pg.container.username, Pg.container.password)
                .schemas(SCHEMA)
                .target(target)
                .load()

        test("V3 keeps dashboards and accounts, turns user sharing into group sharing") {
            // given
            flyway("2").migrate()
            Pg.sql(
                """
                INSERT INTO $SCHEMA.users (id, org_id, email, password_hash, role) VALUES (1, 1, 'a@test.local', 'x', 'admin');
                INSERT INTO $SCHEMA.definitions (org_id, kind, id, body, owner_id) VALUES
                    (1, 'dashboard', 'shared', '{"visibility":"users"}', 1),
                    (1, 'dashboard', 'open', '{"visibility":"all"}', 1),
                    (1, 'dataset', 'climate', '{"visibility":"users"}', NULL);
                """.trimIndent(),
            )

            // when
            flyway("3").migrate()

            // then
            Pg.strings("SELECT id || ' ' || (body ->> 'visibility') FROM $SCHEMA.definitions ORDER BY id") shouldBe
                listOf("climate users", "open all", "shared groups")
            Pg.strings("SELECT id FROM $SCHEMA.definitions WHERE owner_sub IS NOT NULL") shouldBe emptyList()
            Pg.strings("SELECT email FROM $SCHEMA.users") shouldBe listOf("a@test.local")
        }

        test("V6 removes the accounts and keeps the definitions") {
            // given
            flyway("5").migrate()
            val before = Pg.strings("SELECT id || body FROM $SCHEMA.definitions ORDER BY id")

            // when
            flyway("6").migrate()

            // then
            before.size shouldBe 3
            Pg.strings("SELECT id || body FROM $SCHEMA.definitions ORDER BY id") shouldBe before
            Pg.strings(
                """
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = '$SCHEMA' AND table_name IN ('users', 'auth_tokens', 'dashboard_shares')
                """.trimIndent(),
            ) shouldBe emptyList()
        }
    })
