package edu.fudan.campus.classroom.integration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class OutboxMigrationTest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("campus_m2").withUsername("outbox_migration")
            .withPassword(UUID.randomUUID().toString());

    @Test
    void emptyDatabaseReplaysFullSchema() {
        Flyway flyway = configured(null);
        flyway.clean();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(7);
        JdbcTemplate jdbc = jdbc();
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank", String.class))
                .containsExactly("1", "2", "3", "4", "5", "6");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_outbox", Long.class)).isZero();
        assertThat(jdbc.queryForList("SELECT DISTINCT index_name FROM information_schema.statistics "
                + "WHERE table_schema=DATABASE() AND table_name='integration_outbox'", String.class))
                .contains("uk_outbox_command", "idx_outbox_due", "idx_outbox_application");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void v1UpgradeAndSecondMigratePreserveAuditAndOutboxData() {
        Flyway initial = configured("1");
        initial.clean();
        assertThat(initial.migrate().migrationsExecuted).isEqualTo(1);
        JdbcTemplate jdbc = jdbc();
        jdbc.update("INSERT INTO audit_log(operator_id,action,resource_type) VALUES('fixture','keep-existing','migration-test')");
        Flyway latest = configured(null);
        assertThat(latest.migrate().migrationsExecuted).isEqualTo(6);
        jdbc.update("""
                INSERT INTO integration_outbox(application_id,event_type,command_id,aggregate_version,payload,
                    payload_hash,status,next_retry_at,created_at,updated_at)
                VALUES(1,'TEST_DELIVERY','migration-task',1,'{}',?,'READY',NOW(6),NOW(6),NOW(6))
                """, new byte[32]);
        assertThat(latest.migrate().migrationsExecuted).isZero();
        assertThat(jdbc.queryForObject("SELECT action FROM audit_log", String.class)).isEqualTo("keep-existing");
        assertThat(jdbc.queryForObject("SELECT command_id FROM integration_outbox", String.class)).isEqualTo("migration-task");
    }

    @Test
    void aLaterAddedLowerVersionMustNotBeSilentlyIgnored(@TempDir Path temporary) throws Exception {
        Flyway initial = configured(null);
        initial.clean();
        initial.migrate();
        // Synthetic test-only V2 demonstrates the integration-order gate, not the identity schema.
        Files.writeString(temporary.resolve("V2_1__late_prerequisite.sql"), "CREATE TABLE late_prerequisite(id BIGINT PRIMARY KEY);");
        Flyway withLateVersion = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration", "filesystem:" + temporary).load();
        assertThatThrownBy(withLateVersion::migrate).isInstanceOf(FlywayException.class);
        assertThat(jdbc().queryForObject("SELECT COUNT(*) FROM information_schema.tables "
                + "WHERE table_schema=DATABASE() AND table_name='late_prerequisite'", Long.class)).isZero();
    }

    private Flyway configured(String target) {
        var configuration = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").cleanDisabled(false);
        if (target != null) configuration.target(target).sqlMigrationSuffixes(".sql").repeatableSqlMigrationPrefix("SKIP");
        return configuration.load();
    }

    private JdbcTemplate jdbc() {
        return new JdbcTemplate(new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword()));
    }
}
