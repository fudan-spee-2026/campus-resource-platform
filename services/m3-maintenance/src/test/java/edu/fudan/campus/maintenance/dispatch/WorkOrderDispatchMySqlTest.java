package edu.fudan.campus.maintenance.dispatch;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import edu.fudan.campus.maintenance.repair.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static edu.fudan.campus.maintenance.repair.WorkOrderActor.*;
import static org.assertj.core.api.Assertions.*;

/** Real MySQL/MyBatis/Spring transactions. Directory lambdas are explicit M2 test doubles only. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class WorkOrderDispatchMySqlTest {
    private static final Instant FIRST = Instant.parse("2026-11-05T03:04:05.123Z");
    private static final Duration SLA = Duration.ofHours(24); // Test policy, not a frozen public default.
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired edu.fudan.campus.maintenance.repair.ResolutionService resolution;
    @Autowired edu.fudan.campus.maintenance.notification.MailQueue queue;

    @Test
    void lateAssignmentEscalatesOnceAndMailIntentIsIdempotent() {
        var order = create("late");
        dispatch.assign(admin, order.id(), command("3001",0,null));
        jdbc.update("UPDATE work_order SET first_assigned_at=UTC_TIMESTAMP()-INTERVAL 2 DAY, deadline_at=UTC_TIMESTAMP()-INTERVAL 1 DAY");
        resolution.escalate();
        resolution.escalate();
        queue.assignments();
        queue.assignments();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_order_history WHERE action='ESCALATED'",Integer.class)).isOne();
        assertThat(jdbc.queryForList("SELECT recipient_id FROM campus_mail WHERE event_id LIKE 'late-%' AND subject='维修超时升级'",String.class))
                .containsExactlyInAnyOrder("3001", "4001");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM campus_mail WHERE event_id LIKE 'assign-%'",Integer.class)).isOne();
    }

    @Test
    void mailFailureCanRetryWithoutDuplicateDelivery() {
        var client = org.mockito.Mockito.mock(edu.fudan.campus.common.security.CampusHttp.class);
        var sender = org.mockito.Mockito.mock(org.springframework.mail.MailSender.class);
        var delivery = new edu.fudan.campus.maintenance.notification.MailQueue(jdbc,client,sender,"test@example.invalid");
        org.mockito.Mockito.when(client.call("m2",org.springframework.http.HttpMethod.GET,"/internal/users/2001/email",null))
                .thenReturn(com.fasterxml.jackson.databind.node.TextNode.valueOf("reporter@example.invalid"));
        org.mockito.Mockito.doThrow(new org.springframework.mail.MailSendException("fixture"))
                .doNothing().when(sender).send(org.mockito.ArgumentMatchers.any(org.springframework.mail.SimpleMailMessage.class));
        delivery.enqueue("svc-m1","notice","2001","预约提醒","HGX204");
        delivery.enqueue("svc-m1","notice","2001","预约提醒","HGX204");
        delivery.send();
        assertThat(jdbc.queryForObject("SELECT attempts FROM campus_mail WHERE sent_at IS NULL",Integer.class)).isOne();
        jdbc.update("UPDATE campus_mail SET retry_at=UTC_TIMESTAMP()");
        delivery.send();
        delivery.send();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM campus_mail WHERE sent_at IS NOT NULL",Integer.class)).isOne();
        var message = org.mockito.ArgumentCaptor.forClass(org.springframework.mail.SimpleMailMessage.class);
        org.mockito.Mockito.verify(sender,org.mockito.Mockito.times(2)).send(message.capture());
        assertThat(message.getValue().getText()).contains("HGX204");
        assertThat(message.getValue().getTo()).containsExactly("reporter@example.invalid");
    }

    @Test
    void maintenanceRetriesAfterNetworkFailure() {
        var client = org.mockito.Mockito.mock(edu.fudan.campus.common.security.CampusHttp.class);
        var service = new edu.fudan.campus.maintenance.repair.ResolutionService(jdbc,queue,client,
                new org.springframework.transaction.support.TransactionTemplate(transactions));
        var order = create("network");
        var assigned = dispatch.assign(admin,order.id(),command("3001",0,null));
        var worker = actor("3001",READ_ASSIGNED,WORK);
        service.apply(assigned,worker,"start",new edu.fudan.campus.maintenance.repair.ResolutionService.Input(
                1L,null,null,null,null,null));
        org.mockito.Mockito.when(client.call(org.mockito.ArgumentMatchers.eq("m1"),
                org.mockito.ArgumentMatchers.eq(org.springframework.http.HttpMethod.POST),
                org.mockito.ArgumentMatchers.eq("/integration/rooms/off-shelf"),org.mockito.ArgumentMatchers.any()))
                .thenThrow(new org.springframework.web.client.RestClientException("timeout"))
                .thenReturn(com.fasterxml.jackson.databind.node.TextNode.valueOf("ALREADY_APPLIED"));
        service.retry();
        assertThat(reporting.detail(admin,order.id()).order().status()).isEqualTo(WorkOrderStatus.ASSIGNED);
        jdbc.update("UPDATE work_order SET shelf_retry_at=UTC_TIMESTAMP()");
        service.retry();
        service.retry();
        assertThat(reporting.detail(admin,order.id()).order().status()).isEqualTo(WorkOrderStatus.IN_PROGRESS);
        assertThat(reporting.detail(admin,order.id()).history()).hasSize(3);
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    @Autowired WorkOrderStore orders;
    @Autowired WorkOrderAssignmentStore assignments;
    @Autowired JdbcTemplate jdbc;
    private WorkOrderService reporting;
    private WorkOrderDispatchService dispatch;
    private final WorkOrderActor admin = actor("4001", DISPATCH, READ_ALL);
    private final WorkOrderActor reporter = actor("2001", REPORT, READ_SELF);

    @BeforeEach
    void clearFixtures() {
        jdbc.update("DELETE FROM campus_mail");
        jdbc.update("DELETE FROM notification_intent");
        jdbc.update("DELETE FROM work_order_history");
        jdbc.update("DELETE FROM work_order");
        reporting = new WorkOrderService(orders, id -> new RoomDirectory.RoomSnapshot(id, "A101"), clock(FIRST));
        dispatch = service(FIRST, SLA, WorkOrderDispatchMySqlTest::eligible);
    }

    @Test
    void firstAssignmentCommitsOwnerTimestampsHistoryAndIntent() {
        var created = create("first");
        var assigned = dispatch.assign(admin, created.id(), command("3001", 0, null));
        assertThat(assigned.status()).isEqualTo(WorkOrderStatus.ASSIGNED);
        assertThat(assigned.assigneeId()).isEqualTo("3001");
        assertThat(assigned.version()).isEqualTo(1);
        assertThat(assigned.firstAssignedAt()).isEqualTo(FIRST);
        assertThat(assigned.deadlineAt()).isEqualTo(FIRST.plus(SLA));
        assertThat(reporting.detail(admin, created.id()).order()).isEqualTo(assigned);
        assertThat(reporting.detail(admin, created.id()).history()).hasSize(2).last().satisfies(history -> {
            assertThat(history.action()).isEqualTo("ASSIGNED");
            assertThat(history.operatorId()).isEqualTo(admin.userId());
            assertThat(history.fromStatus()).isEqualTo(WorkOrderStatus.REPORTED);
            assertThat(history.toStatus()).isEqualTo(WorkOrderStatus.ASSIGNED);
            assertThat(history.fromAssigneeId()).isNull();
            assertThat(history.toAssigneeId()).isEqualTo("3001");
            assertThat(history.resultingVersion()).isEqualTo(1L);
            assertThat(history.occurredAt()).isEqualTo(FIRST);
        });
        assertThat(jdbc.queryForObject("SELECT first_assigned_at FROM work_order WHERE id = ?",
                LocalDateTime.class, created.id())).isEqualTo(LocalDateTime.ofInstant(FIRST, ZoneOffset.UTC));
        assertIntent(created.id(), 1, "ASSIGNED", null, "3001");
        assertCounts(2, 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ASSIGNED", "IN_PROGRESS"})
    void reassignmentPreservesPhaseAndDeadlineAndRevokesPreviousAssigneeScope(String phase) {
        var created = create("reassign");
        dispatch.assign(admin, created.id(), command("3001", 0, null));
        // IN_PROGRESS is a fixture for this test; no start/M1 confirmation command is claimed.
        jdbc.update("UPDATE work_order SET status = ? WHERE id = ?", phase, created.id());
        var later = service(FIRST.plus(Duration.ofHours(2)), Duration.ofHours(48), WorkOrderDispatchMySqlTest::eligible);
        var changed = later.assign(admin, created.id(), command("3002", 1, "  交接维修 😀  "));
        assertThat(changed.status()).isEqualTo(WorkOrderStatus.valueOf(phase));
        assertThat(changed.assigneeId()).isEqualTo("3002");
        assertThat(changed.version()).isEqualTo(2);
        assertThat(changed.firstAssignedAt()).isEqualTo(FIRST);
        assertThat(changed.deadlineAt()).isEqualTo(FIRST.plus(SLA));
        assertThat(reporting.detail(admin, created.id()).history()).hasSize(3).last().satisfies(history -> {
            assertThat(history.action()).isEqualTo("REASSIGNED");
            assertThat(history.fromStatus()).isEqualTo(changed.status());
            assertThat(history.toStatus()).isEqualTo(changed.status());
            assertThat(history.fromAssigneeId()).isEqualTo("3001");
            assertThat(history.toAssigneeId()).isEqualTo("3002");
            assertThat(history.reason()).isEqualTo("交接维修 😀");
            assertThat(history.resultingVersion()).isEqualTo(2L);
        });
        var oldWorker = actor("3001", WORK, READ_ASSIGNED);
        var newWorker = actor("3002", WORK, READ_ASSIGNED);
        assertCode(() -> reporting.detail(oldWorker, created.id()), CommonErrorCode.NOT_FOUND);
        assertThat(reporting.list(oldWorker, assignedQuery()).total()).isZero();
        assertThat(reporting.list(newWorker, assignedQuery()).items()).extracting(WorkOrder::id).containsExactly(created.id());
        assertCode(() -> oldWorker.requireCurrentWorker(changed), CommonErrorCode.NOT_FOUND);
        assertCode(() -> actor("3001", WORK, READ_ALL).requireCurrentWorker(changed), CommonErrorCode.FORBIDDEN);
        assertThatCode(() -> newWorker.requireCurrentWorker(changed)).doesNotThrowAnyException();
        assertIntent(created.id(), 2, "REASSIGNED", "3001", "3002");
        assertCounts(3, 2);
    }

    @Test
    void concurrentInitialAssignmentsHaveExactlyOneWinnerAndOneIntent() throws Exception {
        var created = create("race");
        var barrier = new CyclicBarrier(2);
        var racing = service(FIRST, SLA, id -> {
            await(barrier); // Both application reads happen before either CAS write.
            return eligible(id);
        });
        var results = race(() -> attempt(racing, created.id(), command("3001", 0, null)),
                () -> attempt(racing, created.id(), command("3002", 0, null)));
        assertThat(results).containsExactlyInAnyOrder("OK", "CONFLICT");
        var winner = reporting.detail(admin, created.id()).order();
        assertThat(winner.version()).isEqualTo(1);
        assertThat(winner.assigneeId()).isIn("3001", "3002");
        assertIntent(created.id(), 1, "ASSIGNED", null, winner.assigneeId());
        assertCounts(2, 1);
        assertCode(() -> dispatch.assign(admin, created.id(), command("3003", 0, "旧请求重放")), CommonErrorCode.CONFLICT);
        assertCounts(2, 1);
    }

    @Test
    void concurrentReassignmentsCannotOverwriteWinnerOrAppendExtraHistory() throws Exception {
        var created = create("reassign-race");
        dispatch.assign(admin, created.id(), command("3001", 0, null));
        var barrier = new CyclicBarrier(2);
        var racing = service(FIRST.plusSeconds(1), SLA, id -> {
            await(barrier);
            return eligible(id);
        });
        assertThat(race(() -> attempt(racing, created.id(), command("3002", 1, "交接 A")),
                () -> attempt(racing, created.id(), command("3003", 1, "交接 B"))))
                .containsExactlyInAnyOrder("OK", "CONFLICT");
        var winner = reporting.detail(admin, created.id()).order();
        assertThat(winner.version()).isEqualTo(2);
        assertThat(winner.deadlineAt()).isEqualTo(FIRST.plus(SLA));
        assertIntent(created.id(), 2, "REASSIGNED", "3001", winner.assigneeId());
        assertCounts(3, 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"work_order_history", "notification_intent"})
    void insertionFailureRollsBackAssignmentVersionHistoryAndIntent(String failingTable) {
        var created = create("rollback");
        // Real database failure after the CAS, using only the test schema's ALTER privilege.
        // Unlike triggers, CHECK injection does not require SUPER when binary logging is enabled.
        String column = failingTable.equals("work_order_history") ? "action" : "event_type";
        jdbc.execute("ALTER TABLE " + failingTable + " ADD CONSTRAINT injected_assignment_failure CHECK ("
                + column + " NOT IN ('ASSIGNED', 'REASSIGNED'))");
        try {
            assertThatThrownBy(() -> dispatch.assign(admin, created.id(), command("3001", 0, null)))
                    .isInstanceOf(DataAccessException.class)
                    .hasStackTraceContaining("injected_assignment_failure");
        } finally {
            jdbc.execute("ALTER TABLE " + failingTable + " DROP CHECK injected_assignment_failure");
        }
        assertThat(reporting.detail(admin, created.id()).order()).isEqualTo(created);
        assertCounts(1, 0);
        dispatch.assign(admin, created.id(), command("3001", 0, null));
        assertCounts(2, 1);
    }

    @Test
    void qualificationFailureOrDependencyOutageNeverChangesPersistedOrder() {
        var created = create("qualification");
        for (var eligibility : List.of(new MaintenanceUserDirectory.Eligibility("3001", false, true),
                new MaintenanceUserDirectory.Eligibility("3001", true, false))) {
            var rejecting = service(FIRST, SLA, id -> eligibility);
            assertCode(() -> rejecting.assign(admin, created.id(), command("3001", 0, null)), CommonErrorCode.BAD_REQUEST);
        }
        var offline = service(FIRST, SLA, id -> { throw new IllegalStateException("M2 unavailable"); });
        assertThatThrownBy(() -> offline.assign(admin, created.id(), command("3001", 0, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(reporting.detail(admin, created.id()).order()).isEqualTo(created);
        assertCounts(1, 0);
    }

    @Test
    void mutationDuringQualificationLookupIsRejectedByDatabaseCas() {
        var created = create("lookup-race");
        var stale = service(FIRST, SLA, id -> {
            dispatch.assign(admin, created.id(), command("3003", 0, null));
            return eligible(id);
        });
        assertCode(() -> stale.assign(admin, created.id(), command("3001", 0, null)), CommonErrorCode.CONFLICT);
        assertThat(reporting.detail(admin, created.id()).order().assigneeId()).isEqualTo("3003");
        assertCounts(2, 1);
    }

    @Test
    void invalidPermissionStateAndReassignmentPayloadHaveNoSideEffects() {
        var created = create("invalid");
        assertCode(() -> dispatch.assign(actor("4001", READ_ALL), created.id(), command("3001", 0, null)), CommonErrorCode.FORBIDDEN);
        assertCode(() -> dispatch.assign(actor("4001", DISPATCH, READ_SELF), created.id(), command("3001", 0, null)), CommonErrorCode.NOT_FOUND);
        dispatch.assign(admin, created.id(), command("3001", 0, null));
        assertCode(() -> dispatch.assign(admin, created.id(), command("3002", 1, " \n")), CommonErrorCode.BAD_REQUEST);
        assertCode(() -> dispatch.assign(admin, created.id(), command("3001", 1, "重复")), CommonErrorCode.CONFLICT);
        for (var status : List.of("PENDING_ACCEPTANCE", "ACCEPTED")) {
            jdbc.update("UPDATE work_order SET status = ? WHERE id = ?", status, created.id());
            assertCode(() -> dispatch.assign(admin, created.id(), command("3002", 1, "非法改派")), CommonErrorCode.CONFLICT);
        }
        assertThat(reporting.detail(admin, created.id()).order().version()).isEqualTo(1);
        assertCounts(2, 1);
    }

    @Test
    void mysqlPersistsFiveHundredSupplementaryCharactersInReassignmentReason() {
        var created = create("unicode");
        dispatch.assign(admin, created.id(), command("3001", 0, null));
        dispatch.assign(admin, created.id(), command("3002", 1, "😀".repeat(500)));
        assertThat(reporting.detail(admin, created.id()).history()).last()
                .satisfies(history -> assertThat(history.reason()).isEqualTo("😀".repeat(500)));
    }

    @Test
    void v3UpgradePreservesV2OrdersAndHistoryWithoutInventingAssignmentFacts() {
        // Separate disposable database: covers an existing V2 database, beyond empty-schema replay.
        try (var legacy = new MySQLContainer<>("mysql:8.4")) {
            legacy.start();
            var source = new DriverManagerDataSource(legacy.getJdbcUrl(), legacy.getUsername(), legacy.getPassword());
            var v2 = Flyway.configure().dataSource(source).target("2").load();
            v2.migrate();
            var old = new JdbcTemplate(source);
            old.update("""
                    INSERT INTO work_order
                      (id, room_id, room_name, reporter_id, description, client_request_id, request_hash, status, created_at)
                    VALUES (1, 101, 'A101', '2001', '原始故障', 'legacy', ?, 'REPORTED', ?)
                    """, "a".repeat(64), LocalDateTime.ofInstant(FIRST, ZoneOffset.UTC));
            old.update("""
                    INSERT INTO work_order_history (work_order_id, action, operator_id, to_status, occurred_at)
                    VALUES (1, 'CREATED', '2001', 'REPORTED', ?)
                    """, LocalDateTime.ofInstant(FIRST, ZoneOffset.UTC));
            var upgrade = Flyway.configure().dataSource(source).load();
            assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(2);
            assertThat(old.queryForObject("SELECT description FROM work_order WHERE id = 1", String.class)).isEqualTo("原始故障");
            var row = old.queryForMap("SELECT first_assigned_at, deadline_at, version FROM work_order WHERE id = 1");
            assertThat(row.get("first_assigned_at")).isNull();
            assertThat(row.get("deadline_at")).isNull();
            assertThat(((Number) row.get("version")).longValue()).isZero();
            assertThat(old.queryForObject("SELECT action FROM work_order_history WHERE work_order_id = 1", String.class)).isEqualTo("CREATED");
            assertThat(old.queryForObject("SELECT resulting_version FROM work_order_history WHERE work_order_id = 1", Long.class)).isNull();
            assertThat(old.queryForObject("SELECT COUNT(*) FROM notification_intent", Integer.class)).isZero();
            assertThat(upgrade.migrate().migrationsExecuted).isZero();
        }
    }

    private WorkOrder create(String key) {
        return reporting.create(reporter, new CreateWorkOrder(101, "灯具故障", key));
    }

    private WorkOrderDispatchService service(Instant now, Duration sla, MaintenanceUserDirectory users) {
        return new WorkOrderDispatchService(assignments, users, clock(now), sla);
    }

    private static MaintenanceUserDirectory.Eligibility eligible(String id) {
        return new MaintenanceUserDirectory.Eligibility(id, true, true);
    }

    private static AssignWorkOrder command(String id, long version, String reason) {
        return new AssignWorkOrder(id, version, reason);
    }

    private static WorkOrderActor actor(String id, String... permissions) {
        return new WorkOrderActor(id, "测试用户", Set.of(permissions));
    }

    private static Clock clock(Instant now) {
        return Clock.fixed(now, ZoneOffset.UTC);
    }

    private static WorkOrderQuery assignedQuery() {
        return new WorkOrderQuery(WorkOrderQuery.Scope.ASSIGNED, null, null, 1, 20);
    }

    private String attempt(WorkOrderDispatchService service, long id, AssignWorkOrder command) {
        try {
            service.assign(admin, id, command);
            return "OK";
        } catch (BusinessException e) {
            if (e.getErrorCode() != CommonErrorCode.CONFLICT) throw e;
            return "CONFLICT";
        }
    }

    private void assertIntent(long id, long version, String type, String previous, String current) {
        var rows = jdbc.queryForList("SELECT * FROM notification_intent WHERE work_order_id = ? AND work_order_version = ?", id, version);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.get("event_type")).isEqualTo(type);
            assertThat(row.get("previous_assignee_id")).isEqualTo(previous);
            assertThat(row.get("assignee_id")).isEqualTo(current);
        });
    }

    private void assertCounts(int histories, int intents) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_order_history", Integer.class)).isEqualTo(histories);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_intent", Integer.class)).isEqualTo(intents);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, CommonErrorCode code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        try {
            var a = executor.submit(first);
            var b = executor.submit(second);
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }
}
