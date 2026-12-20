package edu.fudan.campus.classroom.user;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Real MySQL/Flyway replay checks; Docker absence must fail, not skip. */
@Testcontainers
class IdentityMigrationTest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("campus_m2")
            .withUsername("m2_test")
            .withPassword(UUID.randomUUID().toString());

    @TempDir
    Path migrationDirectory;

    JdbcTemplate jdbc;

    @BeforeEach
    void emptyDatabase() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword()));
        flyway("classpath:db/migration").clean();
    }

    @Test
    void emptyDatabaseReplaysAllMigrationsAndSeedsOnlyIntendedGrants() {
        assertThat(flyway("classpath:db/migration").migrate().migrationsExecuted).isEqualTo(7);
        assertThat(jdbc.queryForList("SHOW TABLES", String.class)).contains(
                "audit_log", "sys_user", "sys_role", "sys_permission", "sys_user_role",
                "sys_role_permission", "flyway_schema_history");
        assertThat(count("sys_user")).isZero();
        assertThat(count("sys_role")).isEqualTo(6);
        assertThat(count("sys_permission")).isEqualTo(20);
        assertThat(grants("STUDENT")).containsExactly("maintenance:accept","maintenance:evaluate","maintenance:read:self","maintenance:report");
        assertThat(grants("APPLICANT")).containsExactly("classroom:apply");
        assertThat(grants("DEPT_APPROVER")).containsExactly("classroom:approve:l1");
        assertThat(grants("CAMPUS_APPROVER")).containsExactly("classroom:approve:l2");
        assertThat(grants("ADMIN")).containsExactly("classroom:integration:retry",
                "classroom:read:all", "config:manage","maintenance:accept","maintenance:dispatch","maintenance:read:all",
                "permission:read", "reservation:read:all","role:manage","room:manage","seat:manage", "user:manage");
        assertThat(flyway("classpath:db/migration").migrate().migrationsExecuted).isZero();
        assertThat(count("sys_role_permission")).isEqualTo(21);
    }

    @Test
    void existingAdministratorGainsAcceptanceOnlyOnce() throws java.sql.SQLException {
        flyway("classpath:db/migration").migrate();
        jdbc.update("""
                DELETE rp FROM sys_role_permission rp JOIN sys_role r ON rp.role_id=r.id
                JOIN sys_permission p ON p.id=rp.permission_id
                WHERE r.code='ADMIN' AND p.code='maintenance:accept'
                """);
        assertThat(grants("ADMIN")).doesNotContain("maintenance:accept");
        try (var connection = jdbc.getDataSource().getConnection()) {
            var script = new org.springframework.core.io.ClassPathResource("db/migration/V6__admin_maintenance_acceptance.sql");
            for (int i=0; i<2; i++) org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(connection, script);
        }
        assertThat(grants("ADMIN")).containsOnlyOnce("maintenance:accept");
    }

    @Test
    void v1UpgradePreservesExistingAuditData() throws IOException {
        copyMigration("V1__init.sql");
        assertThat(flyway(filesystemLocation()).migrate().migrationsExecuted).isEqualTo(1);
        jdbc.update("INSERT INTO audit_log(operator_id, action, detail) VALUES (?, ?, ?)",
                "legacy-operator", "LEGACY_EVENT", "{\"source\":\"v1\"}");

        assertThat(flyway("classpath:db/migration").migrate().migrationsExecuted).isEqualTo(6);
        assertThat(jdbc.queryForMap("SELECT operator_id, action FROM audit_log"))
                .containsEntry("operator_id", "legacy-operator")
                .containsEntry("action", "LEGACY_EVENT");
        assertThat(jdbc.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(detail, '$.source')) "
                + "FROM audit_log", String.class)).isEqualTo("v1");
        assertThat(count("sys_user")).isZero();
    }

    @Test
    void changedRepeatableSeedDoesNotRestoreRevokedGrantsOrOverwriteConfiguration() throws IOException {
        for (String name : new String[]{"V1__init.sql", "V2__identity_rbac.sql", "V3__space_directory.sql","R__seed.sql"}) {
            copyMigration(name);
        }
        flyway(filesystemLocation()).migrate();
        jdbc.update("DELETE rp FROM sys_role_permission rp JOIN sys_role r ON rp.role_id=r.id "
                + "WHERE r.code='APPLICANT'");
        jdbc.update("UPDATE sys_role SET name='自定义申请人', status='DISABLED' WHERE code='APPLICANT'");
        jdbc.update("UPDATE sys_permission SET name='自定义权限名称' WHERE code='classroom:apply'");
        String opaqueHash = "test-fixture-" + UUID.randomUUID();
        jdbc.update("INSERT INTO sys_user(username,password_hash,display_name,status,created_at,updated_at) "
                + "VALUES (?,?,?,'ACTIVE',NOW(6),NOW(6))", "existing-user", opaqueHash, "已有用户");

        // Force real Flyway repeatable execution twice, rather than a no-op migrate().
        for (int replay = 1; replay <= 2; replay++) {
            Files.writeString(migrationDirectory.resolve("R__seed.sql"), "\n-- replay " + replay + "\n",
                    StandardOpenOption.APPEND);
            assertThat(flyway(filesystemLocation()).migrate().migrationsExecuted).isEqualTo(1);
            assertThat(grants("APPLICANT")).isEmpty();
            assertThat(jdbc.queryForMap("SELECT name,status FROM sys_role WHERE code='APPLICANT'"))
                    .containsEntry("name", "自定义申请人").containsEntry("status", "DISABLED");
            assertThat(jdbc.queryForObject("SELECT name FROM sys_permission WHERE code='classroom:apply'",
                    String.class)).isEqualTo("自定义权限名称");
            assertThat(jdbc.queryForObject("SELECT password_hash FROM sys_user WHERE username='existing-user'",
                    String.class)).isEqualTo(opaqueHash);
            assertThat(count("sys_user")).isEqualTo(1);
            assertThat(count("sys_role")).isEqualTo(6);
            assertThat(count("sys_permission")).isEqualTo(20);
            assertThat(count("sys_role_permission")).isEqualTo(20);
        }
    }

    private Flyway flyway(String location) {
        return Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations(location).cleanDisabled(false).load();
    }

    private String filesystemLocation() {
        return "filesystem:" + migrationDirectory.toAbsolutePath();
    }

    private void copyMigration(String name) throws IOException {
        try (var source = new ClassPathResource("db/migration/" + name).getInputStream()) {
            Files.copy(source, migrationDirectory.resolve(name));
        }
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private java.util.List<String> grants(String role) {
        return jdbc.queryForList("SELECT p.code FROM sys_permission p "
                + "JOIN sys_role_permission rp ON rp.permission_id=p.id "
                + "JOIN sys_role r ON r.id=rp.role_id WHERE r.code=? ORDER BY p.code", String.class, role);
    }
}
