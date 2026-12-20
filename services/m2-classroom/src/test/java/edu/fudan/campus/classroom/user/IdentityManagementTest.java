package edu.fudan.campus.classroom.user;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.classroom.auth.IdentityMutationMapper;
import edu.fudan.campus.classroom.auth.IdentityStatus;
import edu.fudan.campus.classroom.auth.PasswordService;
import edu.fudan.campus.classroom.rbac.AuthorizationMapper;
import edu.fudan.campus.classroom.rbac.RoleManagementService;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Committed fixtures and real service transactions, including concurrent connections. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(IdentityManagementTest.FixedTime.class)
@Testcontainers
class IdentityManagementTest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("campus_m2").withUsername("m2_test")
            .withPassword(UUID.randomUUID().toString());
    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 2, 18, 0);

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.flyway.clean-disabled", () -> false);
    }

    @TestConfiguration
    static class FixedTime {
        @Bean @Primary Clock testClock() {
            return Clock.fixed(Instant.parse("2026-11-02T10:00:00Z"), ZoneId.of("Asia/Shanghai"));
        }
    }

    @Autowired UserManagementService users;
    @Autowired RoleManagementService roles;
    @Autowired UserAccountMapper accounts;
    @Autowired AuthorizationMapper authorization;
    @Autowired IdentityMutationMapper mutations;
    @Autowired PasswordService passwords;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager transactions;
    long admin;
    String initialPassword;

    @BeforeEach
    void resetIsolatedContainerDatabase() {
        // Only this class's disposable MySQL container; never the local development database.
        flyway.clean();
        flyway.migrate();
        initialPassword = "fixture-" + UUID.randomUUID();
        jdbc.update("INSERT INTO sys_user(username,password_hash,display_name,status,created_at,updated_at) "
                + "VALUES(?,?,?,'ACTIVE',?,?)", "fixture-admin", passwords.hash(initialPassword), "测试管理员", NOW, NOW);
        admin = jdbc.queryForObject("SELECT id FROM sys_user WHERE username='fixture-admin'", Long.class);
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(?,?)", admin, roleId("ADMIN"));
    }

    @Test
    void createPersistsHashTimestampsAndSafeView() throws Exception {
        String raw = "new-user-" + UUID.randomUUID();
        var created = users.createUser(admin, "new.user", "  测试同学😀  ", "SPEE", " test@example.edu ", raw);
        var stored = accounts.selectById(created.id());
        assertThat(stored.getPasswordHash()).isNotEqualTo(raw);
        assertThat(passwords.matches(raw, stored.getPasswordHash())).isTrue();
        assertThat(created.displayName()).isEqualTo("测试同学😀");
        assertThat(created.email()).isEqualTo("test@example.edu");
        assertThat(created.createdAt()).isEqualTo(NOW);
        assertThat(created.updatedAt()).isEqualTo(NOW);
        assertThat(created.status()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(created.roleIds()).isEmpty();
        assertThat(json.writeValueAsString(created)).doesNotContain("password", raw, stored.getPasswordHash());
    }

    @Test
    void caseInsensitiveDuplicateIsBusinessConflictWithoutLeakingSql() {
        create("duplicate");
        assertThatThrownBy(() -> create("DUPLICATE"))
                .isInstanceOfSatisfying(BusinessException.class, failure -> {
                    assertThat(failure.getErrorCode()).isEqualTo(CommonErrorCode.CONFLICT);
                    assertThat(failure.getCause()).isNull();
                    assertThat(failure.getMessage()).doesNotContain("INSERT", "password_hash");
                });
        assertThat(users.listUsers(admin, 1, 10, "duplicate", null).total()).isEqualTo(1);
    }

    @Test
    void updateClearsNullableFieldsAndUsesServerTimestamp() {
        var user = users.createUser(admin, "profile", "原名", "SPEE", "one@example.edu", initialPassword);
        jdbc.update("UPDATE sys_user SET created_at=?,updated_at=? WHERE id=?", NOW.minusDays(1), NOW.minusDays(1), user.id());
        var changed = users.updateProfile(admin, user.id(), " 新名字 ", null, null);
        assertThat(changed.username()).isEqualTo("profile");
        assertThat(changed.displayName()).isEqualTo("新名字");
        assertThat(changed.departmentCode()).isNull();
        assertThat(changed.email()).isNull();
        assertThat(changed.createdAt()).isEqualTo(NOW.minusDays(1));
        assertThat(changed.updatedAt()).isEqualTo(NOW);
        assertThat(passwords.matches(initialPassword, accounts.selectById(user.id()).getPasswordHash())).isTrue();
    }

    @Test
    void userPagingFiltersLiterallyAndOrdersTiesById() {
        var first = create("page_one");
        var second = create("page_two");
        users.setStatus(admin, first.id(), IdentityStatus.DISABLED);
        var page = users.listUsers(admin, 1, 1, "page_", null);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.records()).extracting(UserManagementService.UserView::id).containsExactly(second.id());
        assertThat(users.listUsers(admin, 2, 1, "page_", null).records())
                .extracting(UserManagementService.UserView::id).containsExactly(first.id());
        assertThat(users.listUsers(admin, 1, 10, "page_", IdentityStatus.DISABLED).records())
                .extracting(UserManagementService.UserView::id).containsExactly(first.id());
        assertThat(users.listUsers(admin, 1, 10, "%", null).total()).isZero();
    }

    @Test
    void ordinaryUserCanReadSelfButCannotEnumerateOrManage() {
        var user = create("ordinary");
        assertThat(users.getUser(user.id(), user.id()).id()).isEqualTo(user.id());
        fails(CommonErrorCode.NOT_FOUND, () -> users.getUser(user.id(), admin));
        fails(CommonErrorCode.FORBIDDEN, () -> users.listUsers(user.id(), 1, 10, null, null));
        fails(CommonErrorCode.FORBIDDEN, () -> users.createUser(user.id(), "forbidden", "用户", null, null, initialPassword));
        fails(CommonErrorCode.FORBIDDEN, () -> users.updateProfile(user.id(), user.id(), "越权", null, null));
        fails(CommonErrorCode.FORBIDDEN, () -> users.setStatus(user.id(), admin, IdentityStatus.DISABLED));
        fails(CommonErrorCode.FORBIDDEN, () -> users.resetPassword(user.id(), admin, initialPassword));
        fails(CommonErrorCode.FORBIDDEN, () -> roles.createRole(user.id(), "BAD", "越权"));
        fails(CommonErrorCode.FORBIDDEN, () -> roles.listRoles(user.id(), 1, 10, null));
        fails(CommonErrorCode.FORBIDDEN, () -> roles.listPermissions(user.id()));
        fails(CommonErrorCode.FORBIDDEN, () -> roles.replaceUserRoles(user.id(), user.id(), List.of(roleId("ADMIN"))));
    }

    @Test
    void disabledAndUnknownActorsHaveNoAuthority() {
        var user = create("disabled");
        users.setStatus(admin, user.id(), IdentityStatus.DISABLED);
        fails(CommonErrorCode.UNAUTHORIZED, () -> users.getUser(user.id(), user.id()));
        fails(CommonErrorCode.UNAUTHORIZED, () -> users.changeOwnPassword(user.id(), initialPassword, initialPassword));
        fails(CommonErrorCode.UNAUTHORIZED, () -> roles.listRoles(Long.MAX_VALUE, 1, 10, null));
        fails(CommonErrorCode.UNAUTHORIZED, () -> users.listUsers(0, 1, 10, null, null));
    }

    @Test
    void ownPasswordRequiresOldPasswordAndAdminCanReset() {
        var user = create("passwords");
        String before = accounts.selectById(user.id()).getPasswordHash();
        String next = "replacement-" + UUID.randomUUID();
        fails(CommonErrorCode.BAD_REQUEST, () -> users.changeOwnPassword(user.id(), "incorrect", next));
        assertThat(accounts.selectById(user.id()).getPasswordHash()).isEqualTo(before);
        users.changeOwnPassword(user.id(), initialPassword, next);
        assertThat(passwords.matches(next, accounts.selectById(user.id()).getPasswordHash())).isTrue();
        assertThat(passwords.matches(initialPassword, accounts.selectById(user.id()).getPasswordHash())).isFalse();
        users.resetPassword(admin, user.id(), initialPassword);
        assertThat(passwords.matches(initialPassword, accounts.selectById(user.id()).getPasswordHash())).isTrue();
        String resetHash = accounts.selectById(user.id()).getPasswordHash();
        fails(CommonErrorCode.BAD_REQUEST, () -> users.resetPassword(admin, user.id(), "short"));
        assertThat(accounts.selectById(user.id()).getPasswordHash()).isEqualTo(resetHash);
    }

    @Test
    void invalidUserFieldsFailBeforeWriting() {
        long count = users.listUsers(admin, 1, 100, null, null).total();
        fails(CommonErrorCode.BAD_REQUEST, () -> users.createUser(admin, "bad name", "用户", null, null, initialPassword));
        fails(CommonErrorCode.BAD_REQUEST, () -> users.createUser(admin, "valid", " ", null, null, initialPassword));
        fails(CommonErrorCode.BAD_REQUEST, () -> users.createUser(admin, "valid", "用户", "bad code", null, initialPassword));
        fails(CommonErrorCode.BAD_REQUEST, () -> users.createUser(admin, "valid", "用户", null, "bad-email", initialPassword));
        fails(CommonErrorCode.BAD_REQUEST, () -> users.createUser(admin, "valid", "用户", null, null, "short"));
        assertThat(users.listUsers(admin, 1, 100, null, null).total()).isEqualTo(count);
        fails(CommonErrorCode.BAD_REQUEST, () -> users.setStatus(admin, admin, null));
        fails(CommonErrorCode.NOT_FOUND, () -> users.resetPassword(admin, Long.MAX_VALUE, initialPassword));
    }

    @Test
    void invalidPagingAndTextAreRejected() {
        fails(CommonErrorCode.BAD_REQUEST, () -> users.listUsers(admin, 0, 10, null, null));
        fails(CommonErrorCode.BAD_REQUEST, () -> users.listUsers(admin, 1, 101, null, null));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.listRoles(admin, 1, 0, null));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.listRoles(admin, 1, 10, "x".repeat(101)));
        fails(CommonErrorCode.BAD_REQUEST, () -> users.updateProfile(admin, admin, "\uD800", null, null));
    }

    @Test
    void rolesCanBeCreatedRenamedDisabledAndPagedWithoutChangingCode() {
        var first = roles.createRole(admin, "CUSTOM_FIRST", " 自定义一 ");
        var second = roles.createRole(admin, "CUSTOM_SECOND", "自定义二");
        assertThat(first.permissionIds()).isEmpty();
        var changed = roles.updateRole(admin, first.id(), " 已修改 ", IdentityStatus.DISABLED);
        assertThat(changed.code()).isEqualTo("CUSTOM_FIRST");
        assertThat(changed.name()).isEqualTo("已修改");
        assertThat(changed.status()).isEqualTo(IdentityStatus.DISABLED);
        var page = roles.listRoles(admin, 1, 1, "CUSTOM_");
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.records()).extracting(RoleManagementService.RoleView::id).containsExactly(second.id());
        fails(CommonErrorCode.CONFLICT, () -> roles.createRole(admin, "CUSTOM_FIRST", "重复"));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.createRole(admin, "invalid-code", "错误"));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.updateRole(admin, first.id(), " ", IdentityStatus.ACTIVE));
    }

    @Test
    void currentPermissionsReflectRoleAndUserChangesImmediately() {
        var operator = create("delegated");
        long delegated = roles.createRole(admin, "DELEGATED", "委派管理").id();
        roles.replacePermissions(admin, delegated, List.of(permissionId("user:manage")));
        roles.replaceUserRoles(admin, operator.id(), List.of(delegated, roleId("APPLICANT")));
        assertThat(users.listUsers(operator.id(), 1, 10, null, null).total()).isEqualTo(2);
        assertThat(authorization.findEffectivePermissionCodes(operator.id())).containsExactly("classroom:apply", "user:manage");
        roles.updateRole(admin, delegated, "委派管理", IdentityStatus.DISABLED);
        fails(CommonErrorCode.FORBIDDEN, () -> users.listUsers(operator.id(), 1, 10, null, null));
        roles.updateRole(admin, delegated, "委派管理", IdentityStatus.ACTIVE);
        assertThat(users.listUsers(operator.id(), 1, 10, null, null).total()).isEqualTo(2);
        roles.replacePermissions(admin, delegated, List.of());
        fails(CommonErrorCode.FORBIDDEN, () -> users.listUsers(operator.id(), 1, 10, null, null));
        users.setStatus(admin, operator.id(), IdentityStatus.DISABLED);
        assertThat(authorization.findEffectivePermissionCodes(operator.id())).isEmpty();
        users.setStatus(admin, operator.id(), IdentityStatus.ACTIVE);
        assertThat(authorization.findEffectivePermissionCodes(operator.id())).containsExactly("classroom:apply");
    }

    @Test
    void permissionCatalogCannotAssignServiceScopes() {
        jdbc.update("INSERT INTO sys_permission(code,name,module,created_at,updated_at) VALUES(?,?,?,?,?)",
                "integration:rooms:block", "测试服务权限", "m1", NOW, NOW);
        var catalog = roles.listPermissions(admin);
        assertThat(catalog).hasSize(20);
        assertThat(catalog).extracting(RoleManagementService.PermissionView::code).doesNotContain("integration:rooms:block");
        var previous = mutations.permissionIds(roleId("APPLICANT"));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.replacePermissions(admin, roleId("APPLICANT"),
                List.of(permissionId("user:manage"), permissionId("integration:rooms:block"))));
        assertThat(mutations.permissionIds(roleId("APPLICANT"))).isEqualTo(previous);
    }

    @Test
    void invalidReferencesDoNotPartiallyReplaceAssociations() {
        var user = create("associations");
        roles.replaceUserRoles(admin, user.id(), List.of(roleId("APPLICANT")));
        fails(CommonErrorCode.NOT_FOUND, () -> roles.replaceUserRoles(admin, user.id(), List.of(roleId("STUDENT"), Long.MAX_VALUE)));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.replaceUserRoles(admin, user.id(), List.of(roleId("ADMIN"), roleId("ADMIN"))));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.replaceUserRoles(admin, user.id(), Arrays.asList((Long) null)));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.replaceUserRoles(admin, user.id(), null));
        fails(CommonErrorCode.BAD_REQUEST, () -> roles.replacePermissions(admin, roleId("APPLICANT"), List.of(Long.MAX_VALUE)));
        assertThat(mutations.roleIds(user.id())).containsExactly(roleId("APPLICANT"));
        assertThat(mutations.permissionIds(roleId("APPLICANT"))).containsExactly(permissionId("classroom:apply"));
    }

    @Test
    void databaseFailureRollsBackDeletionAndEarlierSuccessfulInsert() {
        var user = create("rollback");
        long first = roles.createRole(admin, "ROLLBACK_FIRST", "第一个").id();
        long rejected = roles.createRole(admin, "ROLLBACK_SECOND", "第二个").id();
        roles.replaceUserRoles(admin, user.id(), List.of(roleId("APPLICANT")));
        // Real MySQL failure after DELETE and first INSERT, not a mock of service logic.
        jdbc.execute("ALTER TABLE sys_user_role ADD CONSTRAINT chk_test_assignment CHECK (role_id <> " + rejected + ")");
        assertThatThrownBy(() -> roles.replaceUserRoles(admin, user.id(), List.of(first, rejected)))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(mutations.roleIds(user.id())).containsExactly(roleId("APPLICANT"));
    }

    @Test
    void cannotDisableLastAdministratorAccount() {
        fails(CommonErrorCode.CONFLICT, () -> users.setStatus(admin, admin, IdentityStatus.DISABLED));
        assertThat(accounts.selectById(admin).getStatus()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(mutations.countAdministrators()).isEqualTo(1);
    }

    @Test
    void cannotDisableLastAdministratorRoleAndRenameRollsBack() {
        fails(CommonErrorCode.CONFLICT, () -> roles.updateRole(admin, roleId("ADMIN"), "不得保存", IdentityStatus.DISABLED));
        var stored = roles.listRoles(admin, 1, 10, "ADMIN").records().get(0);
        assertThat(stored.status()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(stored.name()).isEqualTo("系统管理员");
    }

    @Test
    void cannotRevokeLastAdministratorRoles() {
        fails(CommonErrorCode.CONFLICT, () -> roles.replaceUserRoles(admin, admin, List.of()));
        assertThat(mutations.roleIds(admin)).containsExactly(roleId("ADMIN"));
    }

    @Test
    void cannotRevokeLastAdministratorManagementPermission() {
        var before = mutations.permissionIds(roleId("ADMIN"));
        fails(CommonErrorCode.CONFLICT, () -> roles.replacePermissions(admin, roleId("ADMIN"),
                List.of(permissionId("role:manage"), permissionId("permission:read"))));
        assertThat(mutations.permissionIds(roleId("ADMIN"))).isEqualTo(before);
    }

    @Test
    void administratorCapabilityMayBeUnionOfTwoRolesAndDoesNotDependOnRoleName() {
        var successor = create("successor");
        long userManager = roles.createRole(admin, "USER_MANAGER", "用户管理").id();
        long roleManager = roles.createRole(admin, "ROLE_MANAGER", "角色管理").id();
        roles.replacePermissions(admin, userManager, List.of(permissionId("user:manage")));
        roles.replacePermissions(admin, roleManager, List.of(permissionId("role:manage")));
        roles.replaceUserRoles(admin, successor.id(), List.of(userManager, roleManager));
        assertThat(mutations.countAdministrators()).isEqualTo(2);
        roles.replacePermissions(admin, roleId("ADMIN"), List.of(permissionId("permission:read")));
        assertThat(mutations.countAdministrators()).isEqualTo(1);
        fails(CommonErrorCode.CONFLICT, () -> roles.replaceUserRoles(successor.id(), successor.id(), List.of(userManager)));
        assertThat(mutations.roleIds(successor.id())).containsExactlyInAnyOrder(userManager, roleManager);
    }

    @Test
    void disabledRoleDoesNotCountAsAdministratorBackup() {
        var successor = create("inactive-backup");
        long backup = roles.createRole(admin, "BACKUP", "停用备份").id();
        roles.replacePermissions(admin, backup, List.of(permissionId("user:manage"), permissionId("role:manage")));
        roles.updateRole(admin, backup, "停用备份", IdentityStatus.DISABLED);
        roles.replaceUserRoles(admin, successor.id(), List.of(backup));
        fails(CommonErrorCode.CONFLICT, () -> users.setStatus(admin, admin, IdentityStatus.DISABLED));
        assertThat(mutations.countAdministrators()).isEqualTo(1);
    }

    @Test
    void simultaneousSelfDisableLeavesOneAdministrator() throws Exception {
        var other = create("second-admin");
        roles.replaceUserRoles(admin, other.id(), List.of(roleId("ADMIN")));
        race(() -> users.setStatus(admin, admin, IdentityStatus.DISABLED),
                () -> users.setStatus(other.id(), other.id(), IdentityStatus.DISABLED));
        assertThat(mutations.countAdministrators()).isEqualTo(1);
    }

    @Test
    void simultaneousRoleRevocationLeavesOneAdministrator() throws Exception {
        var other = create("second-admin");
        roles.replaceUserRoles(admin, other.id(), List.of(roleId("ADMIN")));
        var operator = create("role-operator");
        long operatorRole = roles.createRole(admin, "ROLE_OPERATOR", "只管角色").id();
        roles.replacePermissions(admin, operatorRole, List.of(permissionId("role:manage")));
        roles.replaceUserRoles(admin, operator.id(), List.of(operatorRole));
        race(() -> roles.replaceUserRoles(operator.id(), admin, List.of()),
                () -> roles.replaceUserRoles(operator.id(), other.id(), List.of()));
        assertThat(mutations.countAdministrators()).isEqualTo(1);
    }

    @Test
    void accountDisableAndRoleDisableShareTheSameInvariantLock() throws Exception {
        var other = create("role-admin");
        long backup = roles.createRole(admin, "CONCURRENT_BACKUP", "并发备份").id();
        roles.replacePermissions(admin, backup, List.of(permissionId("user:manage"), permissionId("role:manage")));
        roles.replaceUserRoles(admin, other.id(), List.of(backup));
        race(() -> users.setStatus(admin, admin, IdentityStatus.DISABLED),
                () -> roles.updateRole(other.id(), backup, "并发备份", IdentityStatus.DISABLED));
        assertThat(mutations.countAdministrators()).isEqualTo(1);
    }

    @Test
    void accountDisableAndPermissionRevocationShareTheSameInvariantLock() throws Exception {
        var other = create("permission-admin");
        long backup = roles.createRole(admin, "CONCURRENT_BACKUP", "并发备份").id();
        roles.replacePermissions(admin, backup, List.of(permissionId("user:manage"), permissionId("role:manage")));
        roles.replaceUserRoles(admin, other.id(), List.of(backup));
        race(() -> users.setStatus(admin, admin, IdentityStatus.DISABLED),
                () -> roles.replacePermissions(other.id(), backup, List.of(permissionId("role:manage"))));
        assertThat(mutations.countAdministrators()).isEqualTo(1);
    }

    @Test
    void incompatibleOuterTransactionCannotSilentlyWeakenTheLockProtocol() {
        var outer = new TransactionTemplate(transactions);
        outer.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThatThrownBy(() -> outer.executeWithoutResult(status -> users.updateProfile(admin, admin, "不得保存", null, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(users.getUser(admin, admin).displayName()).isEqualTo("测试管理员");
    }

    private void race(Runnable first, Runnable second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var a = executor.submit(() -> outcome(start, first));
            var b = executor.submit(() -> outcome(start, second));
            start.countDown();
            assertThat(List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("success", "conflict");
        } finally {
            executor.shutdownNow();
        }
    }

    private String outcome(CountDownLatch start, Runnable action) throws InterruptedException {
        start.await();
        try {
            action.run();
            return "success";
        } catch (BusinessException failure) {
            assertThat(failure.getErrorCode()).isEqualTo(CommonErrorCode.CONFLICT);
            return "conflict";
        }
    }

    private UserManagementService.UserView create(String username) {
        return users.createUser(admin, username, "测试用户", null, null, initialPassword);
    }

    private long roleId(String code) {
        return jdbc.queryForObject("SELECT id FROM sys_role WHERE code=?", Long.class, code);
    }

    private long permissionId(String code) {
        return jdbc.queryForObject("SELECT id FROM sys_permission WHERE code=?", Long.class, code);
    }

    private void fails(CommonErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(code));
    }
}
