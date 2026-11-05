package edu.fudan.campus.maintenance.repair;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static edu.fudan.campus.maintenance.repair.WorkOrderActor.*;
import static org.assertj.core.api.Assertions.*;

/** Requires Docker. Intentionally NOT disabledWithoutDocker: CI must really execute MySQL tests. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class WorkOrderMySqlTest {
    private static final Instant NOW = Instant.parse("2026-11-04T03:04:05.123Z");
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired WorkOrderStore store;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @Autowired Flyway flyway;
    private WorkOrderService service;
    private final WorkOrderActor reporter = actor("2001", REPORT, READ_SELF);

    @BeforeEach
    void clearFixtures() {
        jdbc.update("DELETE FROM notification_intent");
        jdbc.update("DELETE FROM work_order_history");
        jdbc.update("DELETE FROM work_order");
        service = service(id -> new RoomDirectory.RoomSnapshot(id, "测试教室" + id));
    }

    @Test
    void persistsRealOrderAndHistoryWithUtcMillisecondTimestamp() {
        var created = service.create(reporter, command("r1"));
        var detail = service.detail(reporter, created.id());
        assertThat(detail.order()).isEqualTo(created);
        assertThat(created.status()).isEqualTo(WorkOrderStatus.REPORTED);
        assertThat(created.version()).isZero();
        assertThat(created.createdAt()).isEqualTo(NOW);
        assertThat(created.reporterId()).isEqualTo("2001");
        assertThat(created.roomName()).isEqualTo("测试教室101");
        assertThat(detail.history()).singleElement().satisfies(history -> {
            assertThat(history.operatorId()).isEqualTo("2001");
            assertThat(history.action()).isEqualTo("CREATED");
            assertThat(history.toStatus()).isEqualTo(WorkOrderStatus.REPORTED);
            assertThat(history.occurredAt()).isEqualTo(NOW);
        });
        assertThat(jdbc.queryForObject("SELECT created_at FROM work_order WHERE id = ?",
                java.time.LocalDateTime.class, created.id())).isEqualTo(java.time.LocalDateTime.ofInstant(NOW, ZoneOffset.UTC));
    }

    @Test
    void existingRequestReplaysWhenDirectoryIsUnavailableAndChangedPayloadConflicts() {
        var created = service.create(reporter, command("r1"));
        var offline = service(id -> { throw new IllegalStateException("M1 unavailable"); });
        assertThat(offline.create(reporter, command("r1"))).isEqualTo(created);
        assertThatThrownBy(() -> offline.create(reporter, new CreateWorkOrder(102, "另一故障", "r1")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.CONFLICT));
        assertCounts(1, 1);
    }

    @Test
    void uniquenessIsPerReporterAndAsciiKeysAreCaseSensitive() {
        service.create(reporter, command("RequestA"));
        service.create(reporter, command("requesta"));
        service.create(actor("2002", REPORT, READ_SELF), command("RequestA"));
        assertCounts(3, 3);
        assertThat(service.list(reporter, query(WorkOrderQuery.Scope.SELF, 1, 20)).total()).isEqualTo(2);
    }

    @Test
    void concurrentIdenticalRequestsReturnOneOrderAndOneHistory() throws Exception {
        var barrier = new CyclicBarrier(2);
        var racing = service(id -> {
            await(barrier);
            return new RoomDirectory.RoomSnapshot(id, "测试教室");
        });
        var results = race(() -> racing.create(reporter, command("race")),
                () -> racing.create(reporter, command("race")));
        assertThat(results.get(0).id()).isEqualTo(results.get(1).id());
        assertCounts(1, 1);
    }

    @Test
    void concurrentDifferentPayloadsOnSameKeyCannotOverwriteWinner() throws Exception {
        var barrier = new CyclicBarrier(2);
        var racing = service(id -> {
            await(barrier);
            return new RoomDirectory.RoomSnapshot(id, "测试教室");
        });
        var results = race(() -> attempt(racing, new CreateWorkOrder(101, "故障A", "race")),
                () -> attempt(racing, new CreateWorkOrder(101, "故障B", "race")));
        assertThat(results).containsExactlyInAnyOrder("CREATED", "CONFLICT");
        assertCounts(1, 1);
        assertThat(service.list(reporter, query(WorkOrderQuery.Scope.SELF, 1, 20)).items())
                .singleElement().extracting(WorkOrder::description).isIn("故障A", "故障B");
    }

    @Test
    void sqlScopesApplyToCountsPagesAndFiltersWithoutLeakingOtherUsers() {
        var a = service.create(reporter, command("a"));
        var b = service.create(reporter, new CreateWorkOrder(102, "故障B", "b"));
        var c = service.create(actor("2002", REPORT, READ_SELF), command("c"));
        // Deliberately isolates query scoping; dispatch behavior is covered by WorkOrderDispatchMySqlTest.
        jdbc.update("UPDATE work_order SET assignee_id = ? WHERE id = ?", "3001", c.id());
        var page1 = service.list(reporter, query(WorkOrderQuery.Scope.SELF, 1, 1));
        assertThat(page1.total()).isEqualTo(2);
        assertThat(page1.items()).extracting(WorkOrder::id).containsExactly(b.id());
        assertThat(service.list(reporter, query(WorkOrderQuery.Scope.SELF, 2, 1)).items())
                .extracting(WorkOrder::id).containsExactly(a.id());
        assertThat(service.list(reporter, new WorkOrderQuery(null, WorkOrderStatus.REPORTED, 102L, 1, 20)).items())
                .extracting(WorkOrder::id).containsExactly(b.id());
        assertThat(service.list(reporter, new WorkOrderQuery(null, WorkOrderStatus.ACCEPTED, null, 1, 20)).total()).isZero();
        var assigned = service.list(actor("3001", READ_ASSIGNED), query(WorkOrderQuery.Scope.ASSIGNED, 1, 20));
        assertThat(assigned.total()).isEqualTo(1);
        assertThat(assigned.items()).extracting(WorkOrder::id).containsExactly(c.id());
        assertThat(service.list(actor("4001", READ_ALL), query(WorkOrderQuery.Scope.ALL, 1, 20)).total()).isEqualTo(3);
        assertThat(service.list(reporter, query(WorkOrderQuery.Scope.SELF, 99, 20)).items()).isEmpty();
        assertThatThrownBy(() -> service.list(reporter, query(WorkOrderQuery.Scope.ALL, 1, 20)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void invisibleDetailAndHistoryAreNotReturned() {
        var created = service.create(reporter, command("r1"));
        assertThatThrownBy(() -> service.detail(actor("2002", READ_SELF), created.id()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.NOT_FOUND));
        assertThat(service.detail(actor("4001", READ_ALL), created.id()).history()).hasSize(1);
    }

    @Test
    void orderAndHistoryParticipateInTheSameRealDatabaseTransaction() {
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            var created = service.create(reporter, command("rollback"));
            assertThat(service.detail(reporter, created.id()).history()).hasSize(1);
            throw new IllegalStateException("injected transaction rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertCounts(0, 0);
        service.create(reporter, command("rollback"));
        assertCounts(1, 1);
    }

    @Test
    void mysqlPersistsSupplementaryUnicodeAtTheDeclaredCharacterLimit() {
        String description = "😀".repeat(2000);
        var created = service.create(reporter, new CreateWorkOrder(101, description, "unicode"));
        assertThat(service.detail(reporter, created.id()).order().description()).isEqualTo(description);
    }

    @Test
    void flywayReplaysFromEmptyOnStartupAndSecondMigrateDoesNotReapplyScripts() {
        var created = service.create(reporter, command("r1"));
        assertThat(flyway.info().current().getVersion().toString()).isEqualTo("3");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(service.detail(reporter, created.id()).history()).hasSize(1);
    }

    private WorkOrderService service(RoomDirectory rooms) {
        return new WorkOrderService(store, rooms, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static WorkOrderActor actor(String id, String... permissions) {
        return new WorkOrderActor(id, "测试用户", Set.of(permissions));
    }

    private static CreateWorkOrder command(String key) {
        return new CreateWorkOrder(101, "灯具故障", key);
    }

    private static WorkOrderQuery query(WorkOrderQuery.Scope scope, int page, int size) {
        return new WorkOrderQuery(scope, null, null, page, size);
    }

    private static String attempt(WorkOrderService service, CreateWorkOrder command) {
        try {
            service.create(actor("2001", REPORT, READ_SELF), command);
            return "CREATED";
        } catch (BusinessException e) {
            if (e.getErrorCode() != CommonErrorCode.CONFLICT) throw e;
            return "CONFLICT";
        }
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

    private void assertCounts(int orders, int histories) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_order", Integer.class)).isEqualTo(orders);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_order_history", Integer.class)).isEqualTo(histories);
    }
}
