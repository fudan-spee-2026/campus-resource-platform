package edu.fudan.campus.classroom.user;

import edu.fudan.campus.classroom.auth.IdentityApi;
import edu.fudan.campus.classroom.auth.IdentityStatus;
import edu.fudan.campus.classroom.auth.PasswordService;
import edu.fudan.campus.classroom.rbac.AuthorizationMapper;
import edu.fudan.campus.classroom.rbac.Permission;
import edu.fudan.campus.classroom.rbac.PermissionMapper;
import edu.fudan.campus.classroom.rbac.Role;
import edu.fudan.campus.classroom.rbac.RoleMapper;
import edu.fudan.campus.common.security.Actor;
import edu.fudan.campus.common.security.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real Spring/MyBatis/MySQL behavior. Each test rolls back its own fixtures. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(IdentityDatabaseTest.FixedTime.class)
@Testcontainers
@Transactional
class IdentityDatabaseTest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("campus_m2")
            .withUsername("m2_test")
            .withPassword(UUID.randomUUID().toString());

    static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 2, 10, 30);

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired edu.fudan.campus.classroom.space.SpaceDirectory directory;
    @Autowired edu.fudan.campus.classroom.application.ApplicationApi applications;

    @Test
    void directoryPreservesLegacyIdsAndIgnoresStaleImports() {
        var legacy = new edu.fudan.campus.common.space.Space(71L,"A102","A","SPEE",
                java.time.LocalTime.of(8,0),java.time.LocalTime.of(22,0),1,0);
        var initial = directory.bootstrap(java.util.List.of(legacy)).getData();
        assertThat(initial).hasSize(1);
        assertThat(initial.get(0).id()).isEqualTo(71);
        var edited = new edu.fudan.campus.common.space.Space(71L,"A102","B","SPEE",legacy.openTime(),legacy.closeTime(),0,1);
        assertThat(directory.update(71,edited).getData().version()).isEqualTo(2);
        assertThat(directory.bootstrap(java.util.List.of(legacy)).getData().get(0).status()).isZero();
        assertThatThrownBy(() -> directory.update(71,edited)).isInstanceOf(edu.fudan.campus.common.exception.BusinessException.class);
    }

    @Test
    void expiredConfirmationQueuesOneCompensatingRelease() {
        directory.bootstrap(java.util.List.of());
        jdbc.update("""
            INSERT INTO room_application(applicant_id,department,room_id,room_name,date,start_hour,end_hour,
                purpose,status,version,first_approver,expires_at,request_id,fingerprint)
            VALUES(7,'SPEE',1,'HGX204',CURRENT_DATE,10,11,'考试','CONFIRMING',2,8,?,'expire','example')
            """,NOW.minusMinutes(1));
        applications.expire();
        applications.expire();
        assertThat(jdbc.queryForObject("SELECT status FROM room_application",String.class)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_outbox WHERE event_type='RELEASE'",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM application_history",Integer.class)).isOne();
        assertThat(jdbc.queryForMap("""
                SELECT payload->>'$.action' action_name, payload->>'$.roomId' room_id,
                       payload->>'$.hourSlots' slots FROM integration_outbox WHERE event_type='RELEASE'
                """)).containsEntry("action_name","RELEASE").containsEntry("room_id","1").containsEntry("slots","[10]");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_outbox WHERE event_type='BLOCK'",Integer.class)).isZero();
    }

    private record ReviewCase(String action, boolean secondLevel, String input, String expected) {}

    static Stream<ReviewCase> reviewCases() {
        String limit = "😀".repeat(500);
        return Stream.of(
                new ReviewCase("reject", false, "  调整时间  ", "调整时间"),
                new ReviewCase("reject", true, " " + limit + " ", limit),
                new ReviewCase("reject", false, limit, limit),
                new ReviewCase("reject", false, "   ", null),
                new ReviewCase("reject", true, limit + "字", null),
                new ReviewCase("approve", false, limit, limit),
                new ReviewCase("approve", false, limit + "字", null),
                new ReviewCase("cancel", true, limit, limit),
                new ReviewCase("cancel", true, limit + "字", null));
    }

    @ParameterizedTest(name = "review comment case {index}")
    @MethodSource("reviewCases")
    void reviewPersistsOnlyValidatedComment(ReviewCase test) throws Exception {
        directory.bootstrap(java.util.List.of());
        var reviewer = user("reviewer", "fixture-" + UUID.randomUUID());
        var role = role("TEST_REVIEWER");
        grant(role, test.secondLevel() ? "classroom:approve:l2" : "classroom:approve:l1");
        assign(reviewer, role);
        int version = test.secondLevel() ? 1 : 0;
        String pending = test.secondLevel() ? "PENDING_L2" : "PENDING_L1";
        jdbc.update("""
                INSERT INTO room_application(applicant_id,department,room_id,room_name,date,start_hour,end_hour,
                    purpose,status,version,first_approver,expires_at,request_id,fingerprint)
                VALUES(?,'SPEE',1,'HGX204',?,10,11,'考试',?,?,?,?,'review','example')
                """, test.action().equals("cancel") ? reviewer.getId() : reviewer.getId() + 1, NOW.toLocalDate().plusDays(1), pending, version,
                test.secondLevel() ? reviewer.getId() + 2 : null, NOW.plusHours(1));
        long id = jdbc.queryForObject("SELECT id FROM room_application WHERE request_id='review'", Long.class);
        var mvc = MockMvcBuilders.standaloneSetup(applications)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        var actor = new Actor(reviewer.getId().toString(), "审批人", "SPEE", Set.of());
        String next = switch (test.action()) {
            case "approve" -> "PENDING_L2";
            case "cancel" -> "CANCELLED";
            case "reject" -> "REJECTED";
            default -> throw new AssertionError(test.action());
        };
        boolean valid = test.expected() != null;
        try {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null));
            mvc.perform(post("/applications/{id}/{action}", id, test.action()).contentType("application/json")
                    .content("""
                            {"expectedVersion":%d,"comment":"%s"}
                            """.formatted(version, test.input())))
                    .andExpect(valid ? status().isOk() : status().isBadRequest());
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(jdbc.queryForMap("SELECT status,version FROM room_application WHERE id=?", id))
                .containsEntry("status", valid ? next : pending)
                .containsEntry("version", valid ? version + 1L : (long) version);
        var comments = jdbc.queryForList("SELECT comment FROM application_history WHERE application_id=?", String.class, id);
        if (valid) assertThat(comments).containsExactly(test.expected());
        else assertThat(comments).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_outbox WHERE application_id=?", Integer.class, id))
                .isEqualTo(valid ? 1 : 0);
    }

    @Test
    void reviewedSeparatesPersonalDecisionsFromCurrentStatus() throws Exception {
        directory.bootstrap(java.util.List.of());
        var first = user("first-review", "fixture-" + UUID.randomUUID());
        var second = user("second-review", "fixture-" + UUID.randomUUID());
        var other = user("other-review", "fixture-" + UUID.randomUUID());
        var l1 = role("TEST_FIRST_REVIEW");
        var l2 = role("TEST_SECOND_REVIEW");
        grant(l1, "classroom:approve:l1");
        grant(l2, "classroom:approve:l2");
        assign(first, l1);
        assign(other, l1);
        assign(second, l2);
        var mvc = MockMvcBuilders.standaloneSetup(applications)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        String path = "/approvals/reviewed";
        try {
            asReviewer(first);
            for (int i = 1; i <= 2; i++) {
                jdbc.update("""
                        INSERT INTO room_application(id,applicant_id,department,room_id,room_name,date,start_hour,end_hour,
                            purpose,status,expires_at,request_id,fingerprint)
                        VALUES(?,99999,'SPEE',1,?,?,10,11,'考试','PENDING_L1',?,?,'example')
                        """, i, "教室" + i, NOW.toLocalDate().plusDays(1), NOW.plusHours(1), "review-" + i);
                mvc.perform(post("/applications/{id}/approve", i).contentType("application/json")
                        .content("""
                                {"expectedVersion":0,"comment":"初审同意"}
                                """)).andExpect(status().isOk());
            }
            asReviewer(second);
            mvc.perform(post("/applications/1/reject").contentType("application/json")
                    .content("""
                            {"expectedVersion":1,"comment":"复审驳回"}
                            """)).andExpect(status().isOk());
            mvc.perform(get(path).param("decision","REJECT"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].level").value(2))
                    .andExpect(jsonPath("$.data.records[0].comment").value("复审驳回"));

            asReviewer(first);
            mvc.perform(get(path).param("page","2").param("size","1"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2))
                    .andExpect(jsonPath("$.data.records.length()").value(1))
                    .andExpect(jsonPath("$.data.records[0].application.id").value("1"))
                    .andExpect(jsonPath("$.data.records[0].application.status").value("REJECTED"))
                    .andExpect(jsonPath("$.data.records[0].decision").value("APPROVE"))
                    .andExpect(jsonPath("$.data.records[0].comment").value("初审同意"));
            mvc.perform(get(path).param("room","室2").param("date",NOW.toLocalDate().toString()).param("decision","APPROVE"))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.records[0].application.status").value("PENDING_L2"));
            mvc.perform(get(path).param("date",NOW.toLocalDate().plusDays(1).toString()))
                    .andExpect(jsonPath("$.data.total").value(0));
            mvc.perform(get(path).param("decision","REJECT")).andExpect(jsonPath("$.data.total").value(0));
            mvc.perform(get(path).param("size","101")).andExpect(status().isBadRequest());
            mvc.perform(get("/applications/1/history")).andExpect(jsonPath("$.data[1].comment").value("复审驳回"));
            asReviewer(other);
            mvc.perform(get(path)).andExpect(jsonPath("$.data.total").value(0));
            asReviewer(first);
            first.setDepartmentCode("OTHER");
            users.updateById(first);
            mvc.perform(get(path)).andExpect(jsonPath("$.data.total").value(0));
            mvc.perform(get("/applications/1/history")).andExpect(status().isNotFound());
            asReviewer(user("non-reviewer", "fixture-" + UUID.randomUUID()));
            mvc.perform(get(path)).andExpect(status().isForbidden());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void asReviewer(UserAccount account) {
        var actor = new Actor(account.getId().toString(), account.getUsername(), account.getDepartmentCode(), Set.of());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null));
    }

    @Autowired IdentityApi identity;

    @Test
    void userPageBatchesQueriesAndPreservesAssignedRoles() throws Exception {
        var admin = user("page-admin", "fixture-" + UUID.randomUUID());
        var manager = role("TEST_MANAGER");
        grant(manager, "user:manage");
        assign(admin, manager);
        var shared = role("TEST_SHARED");
        grant(shared, "classroom:read:all");
        grant(shared, "classroom:apply");
        var disabled = role("TEST_DISABLED");
        disabled.setStatus(IdentityStatus.DISABLED);
        roles.updateById(disabled);
        var plain = user("batch-plain", "fixture-" + UUID.randomUUID());
        var single = user("batch-single", "fixture-" + UUID.randomUUID());
        var multi = user("batch-multi", "fixture-" + UUID.randomUUID());
        assign(single, shared);
        assign(multi, disabled);
        assign(multi, shared);

        var mvc = MockMvcBuilders.standaloneSetup(identity).build();
        var actor = new Actor(admin.getId().toString(), "管理员", "SPEE", Set.of());
        try {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null));
            sqlSession.clearCache();
            long before = selectCount();
            mvc.perform(get("/users").param("keyword", "batch-").param("size", "1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(3))
                    .andExpect(jsonPath("$.data.records.length()").value(1))
                    .andExpect(jsonPath("$.data.records[0].id").value(multi.getId().toString()));
            long one = selectCount() - before;

            sqlSession.clearCache();
            before = selectCount();
            mvc.perform(get("/users").param("keyword", "batch-").param("size", "3"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(3))
                    .andExpect(jsonPath("$.data.records[0].username").value("batch-multi"))
                    .andExpect(jsonPath("$.data.records[0].roles.length()").value(2))
                    .andExpect(jsonPath("$.data.records[0].roles[0].id").value(shared.getId().toString()))
                    .andExpect(jsonPath("$.data.records[0].roles[0].permissions[0]").value("classroom:apply"))
                    .andExpect(jsonPath("$.data.records[0].roles[0].permissions[1]").value("classroom:read:all"))
                    .andExpect(jsonPath("$.data.records[0].roles[1].status").value("DISABLED"))
                    .andExpect(jsonPath("$.data.records[0].roles[1].permissions").isEmpty())
                    .andExpect(jsonPath("$.data.records[1].id").value(single.getId().toString()))
                    .andExpect(jsonPath("$.data.records[1].roles.length()").value(1))
                    .andExpect(jsonPath("$.data.records[2].id").value(plain.getId().toString()))
                    .andExpect(jsonPath("$.data.records[2].roles").isEmpty())
                    .andExpect(jsonPath("$.data.records[0].passwordHash").doesNotExist());
            long three = selectCount() - before;
            System.out.printf("GET /users SELECTs: 1 user = %d, 3 users = %d%n", one, three);
            assertThat(three).as("SELECTs for 3 users vs 1 user").isEqualTo(one);
            assertThat(one).isBetween(1L, 6L);

            mvc.perform(get("/users").param("keyword", "batch-").param("page", "2").param("size", "3"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(3))
                    .andExpect(jsonPath("$.data.records").isEmpty());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    // MyBatis and JdbcTemplate share the test transaction's MySQL session.
    private long selectCount() {
        return jdbc.queryForObject("SHOW SESSION STATUS LIKE 'Com_select'", (rs, row) -> rs.getLong(2));
    }

    @Autowired UserAccountMapper users;
    @Autowired RoleMapper roles;
    @Autowired PermissionMapper permissions;
    @Autowired AuthorizationMapper authorization;
    @Autowired PasswordService passwords;
    @Autowired JdbcTemplate jdbc;
    @Autowired SqlSessionTemplate sqlSession;

    @TestConfiguration
    static class FixedTime {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Instant.parse("2026-11-02T02:30:00Z"), ZoneId.of("Asia/Shanghai"));
        }
    }

    @Test
    void userRoundTripHashesPasswordAndFillsServerTimestamps() {
        String raw = "test-only-" + UUID.randomUUID();
        UserAccount account = user("round-trip", raw);
        assertThat(account.getId()).isPositive();
        UserAccount stored = users.selectById(account.getId());
        assertThat(stored.getPasswordHash()).isNotEqualTo(raw);
        assertThat(passwords.matches(raw, stored.getPasswordHash())).isTrue();
        assertThat(passwords.matches(raw + "x", stored.getPasswordHash())).isFalse();
        assertThat(stored.getStatus()).isEqualTo(IdentityStatus.ACTIVE);
        assertThat(stored.getDepartmentCode()).isEqualTo("SPEE");
        assertThat(stored.getCreatedAt()).isEqualTo(NOW);
        assertThat(stored.getUpdatedAt()).isEqualTo(NOW);

        LocalDateTime previous = NOW.minusDays(1);
        jdbc.update("UPDATE sys_user SET created_at=?,updated_at=? WHERE id=?",
                previous, previous, account.getId());
        // Fixture SQL bypasses MyBatis; invalidate its first-level read cache.
        sqlSession.clearCache();
        stored = users.selectById(account.getId());
        stored.setDisplayName("已更新");
        assertThat(users.updateById(stored)).isEqualTo(1);
        UserAccount updated = users.selectById(account.getId());
        assertThat(updated.getDisplayName()).isEqualTo("已更新");
        assertThat(updated.getCreatedAt()).isEqualTo(previous);
        assertThat(updated.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void roleAndPermissionMappersFillTimestampsAndReadBack() {
        Role role = role("CUSTOM");
        Permission permission = new Permission();
        permission.setCode("test:permission");
        permission.setName("测试权限");
        permission.setModule("m2");
        assertThat(permissions.insert(permission)).isEqualTo(1);
        assertThat(roles.selectById(role.getId()).getCreatedAt()).isEqualTo(NOW);
        assertThat(permissions.selectById(permission.getId()).getCreatedAt()).isEqualTo(NOW);
        jdbc.update("UPDATE sys_role SET updated_at=? WHERE id=?", NOW.minusDays(1), role.getId());
        jdbc.update("UPDATE sys_permission SET updated_at=? WHERE id=?", NOW.minusDays(1), permission.getId());
        role = roles.selectById(role.getId());
        permission = permissions.selectById(permission.getId());
        role.setName("修改角色");
        permission.setName("修改权限");
        roles.updateById(role);
        permissions.updateById(permission);
        assertThat(roles.selectById(role.getId()).getUpdatedAt()).isEqualTo(NOW);
        assertThat(permissions.selectById(permission.getId()).getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    void effectivePermissionsAreDistinctUnionAndReflectRevocationAndDisabledRoles() {
        UserAccount account = user("multi-role", "fixture-" + UUID.randomUUID());
        Role first = role("TEST_FIRST");
        Role second = role("TEST_SECOND");
        grant(first, "classroom:apply");
        grant(first, "classroom:read:all");
        grant(second, "classroom:apply");
        grant(second, "classroom:approve:l1");
        assign(account, first);
        assign(account, second);
        assertThat(authorization.findActiveRoleCodes(account.getId()))
                .containsExactly("TEST_FIRST", "TEST_SECOND");
        assertThat(authorization.findEffectivePermissionCodes(account.getId()))
                .containsExactly("classroom:apply", "classroom:approve:l1", "classroom:read:all");

        second.setStatus(IdentityStatus.DISABLED);
        roles.updateById(second);
        assertThat(authorization.findActiveRoleCodes(account.getId())).containsExactly("TEST_FIRST");
        assertThat(authorization.findEffectivePermissionCodes(account.getId()))
                .containsExactly("classroom:apply", "classroom:read:all");
        jdbc.update("DELETE rp FROM sys_role_permission rp JOIN sys_permission p ON p.id=rp.permission_id "
                + "WHERE rp.role_id=? AND p.code='classroom:apply'", first.getId());
        sqlSession.clearCache();
        assertThat(authorization.findEffectivePermissionCodes(account.getId()))
                .containsExactly("classroom:read:all");
    }

    @Test
    void disabledUserAndUnassignedUserReceiveNoAuthority() {
        UserAccount account = user("disabled", "fixture-" + UUID.randomUUID());
        assertThat(authorization.findActiveRoleCodes(account.getId())).isEmpty();
        assertThat(authorization.findEffectivePermissionCodes(account.getId())).isEmpty();
        Role role = role("TEST_ENABLED");
        assign(account, role);
        grant(role, "classroom:apply");
        assertThat(authorization.findEffectivePermissionCodes(account.getId())).containsExactly("classroom:apply");
        account.setStatus(IdentityStatus.DISABLED);
        users.updateById(account);
        assertThat(authorization.findActiveRoleCodes(account.getId())).isEmpty();
        assertThat(authorization.findEffectivePermissionCodes(account.getId())).isEmpty();
        assertThat(authorization.findEffectivePermissionCodes(Long.MAX_VALUE)).isEmpty();
    }

    @Test
    void mysqlRejectsDuplicateUsernameAssociationsAndMissingForeignKeys() {
        UserAccount account = user("case-name", "fixture-" + UUID.randomUUID());
        UserAccount duplicate = users.selectById(account.getId());
        duplicate.setId(null);
        duplicate.setUsername("CASE-NAME");
        assertThatThrownBy(() -> users.insert(duplicate)).isInstanceOf(DuplicateKeyException.class);
        Role role = role("TEST_CONSTRAINT");
        assign(account, role);
        assertThatThrownBy(() -> assign(account, role)).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES (?,?)",
                Long.MAX_VALUE, role.getId())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO sys_role_permission(role_id,permission_id) VALUES (?,?)",
                role.getId(), Long.MAX_VALUE)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE sys_user SET status='INVALID' WHERE id=?", account.getId()))
                .isInstanceOfSatisfying(UncategorizedSQLException.class, failure ->
                        assertThat(failure.getSQLException().getErrorCode()).isEqualTo(3819));
    }

    private UserAccount user(String username, String rawPassword) {
        UserAccount account = new UserAccount();
        account.setUsername(username);
        account.setDisplayName("测试用户");
        account.setDepartmentCode("SPEE");
        account.setStatus(IdentityStatus.ACTIVE);
        account.setPasswordHash(passwords.hash(rawPassword));
        assertThat(users.insert(account)).isEqualTo(1);
        return account;
    }

    private Role role(String code) {
        Role role = new Role();
        role.setCode(code);
        role.setName("测试角色");
        role.setStatus(IdentityStatus.ACTIVE);
        assertThat(roles.insert(role)).isEqualTo(1);
        return role;
    }

    private void assign(UserAccount user, Role role) {
        jdbc.update("INSERT INTO sys_user_role(user_id,role_id) VALUES (?,?)", user.getId(), role.getId());
    }

    private void grant(Role role, String permission) {
        assertThat(jdbc.update("INSERT INTO sys_role_permission(role_id,permission_id) "
                + "SELECT ?,id FROM sys_permission WHERE code=?", role.getId(), permission)).isEqualTo(1);
    }
}
