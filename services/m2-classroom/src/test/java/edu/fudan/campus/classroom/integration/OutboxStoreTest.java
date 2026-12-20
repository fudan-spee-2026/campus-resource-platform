package edu.fudan.campus.classroom.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.classroom.integration.OutboxStore.Command;
import edu.fudan.campus.classroom.integration.OutboxStore.FailureCategory;
import edu.fudan.campus.classroom.integration.OutboxStore.Lease;
import edu.fudan.campus.classroom.integration.OutboxStore.Status;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real committed MySQL fixtures and Spring transaction proxies; no test-level transaction. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(OutboxStoreTest.TimeConfiguration.class)
@Testcontainers
class OutboxStoreTest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("campus_m2").withUsername("outbox_test")
            .withPassword(UUID.randomUUID().toString());
    static final Instant NOW = Instant.parse("2026-11-02T12:00:00.123456Z");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.flyway.clean-disabled", () -> false);
    }

    @TestConfiguration
    static class TimeConfiguration {
        @Bean @Primary MutableClock testClock() { return new MutableClock(new AtomicReference<>(NOW), ZoneOffset.UTC); }
        // Prove primary-clock selection remains valid when another module-local Clock is present.
        @Bean Clock secondaryClock() { return Clock.fixed(NOW.minus(Duration.ofDays(1)), ZoneId.of("Asia/Shanghai")); }
    }

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> current;
        private final ZoneId zone;
        MutableClock(AtomicReference<Instant> current, ZoneId zone) { this.current = current; this.zone = zone; }
        void set(Instant now) { current.set(now); }
        void advance(Duration duration) { current.updateAndGet(value -> value.plus(duration)); }
        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return new MutableClock(current, zone); }
        @Override public Instant instant() { return current.get(); }
    }

    @Autowired OutboxStore store;
    @Autowired OutboxPolicy policy;
    @Autowired JdbcTemplate jdbc;
    @Autowired Flyway flyway;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired MutableClock clock;
    @Autowired ObjectMapper json;
    @Autowired ApplicationContext context;
    TransactionTemplate transaction;

    @BeforeEach
    void isolatedDatabase() {
        // Disposable Testcontainers DB only; no developer data or Compose volume is touched.
        flyway.clean();
        flyway.migrate();
        clock.set(NOW);
        transaction = new TransactionTemplate(transactionManager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Test
    void producerRequiresAnExistingWriteTransaction() {
        assertThatThrownBy(() -> store.enqueue(command("no-tx"))).isInstanceOf(IllegalTransactionStateException.class);
        var readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        assertThatThrownBy(() -> readOnly.execute(status -> store.enqueue(command("read-only"))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(count()).isZero();
    }

    @Test
    void businessFixtureAndTaskCommitTogether() {
        long id = transaction.execute(status -> {
            businessEvent("committed");
            return store.enqueue(command("committed"));
        });
        assertThat(id).isPositive();
        assertThat(businessCount()).isEqualTo(1);
        var task = store.find("committed").orElseThrow();
        assertThat(task.status()).isEqualTo(Status.READY);
        assertThat(task.createdAt()).isEqualTo(NOW);
        assertThat(task.nextRetryAt()).isEqualTo(NOW);
        assertThat(jdbc.queryForObject("SELECT created_at FROM integration_outbox WHERE id=?", LocalDateTime.class, id))
                .isEqualTo(LocalDateTime.of(2026, 11, 2, 20, 0, 0, 123456000));
    }

    @Test
    void businessFailureRollsBackTaskAndBusinessFixture() {
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            businessEvent("rolled-back");
            store.enqueue(command("rolled-back"));
            throw new IllegalStateException("test rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(count()).isZero();
        assertThat(businessCount()).isZero();
    }

    @Test
    void reorderedNestedJsonReusesTheOriginalTaskWithoutResettingIt() {
        var first = new Command(7, "TEST_DELIVERY", "canonical", 2, "{\"b\":2,\"a\":{\"z\":0,\"y\":[1,2]}}");
        long id = enqueue(first);
        Lease lease = store.claim(1).get(0);
        store.retry(lease, FailureCategory.TRANSPORT, null);
        var before = store.find("canonical").orElseThrow();
        var reordered = new Command(7, "TEST_DELIVERY", "canonical", 2, " {\"a\":{\"y\":[1,2],\"z\":0},\"b\":2} ");
        assertThat(enqueue(reordered)).isEqualTo(id);
        assertThat(store.find("canonical").orElseThrow()).isEqualTo(before);
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void changedPayloadOrMetadataConflictsAndRollsBackCaller() {
        enqueue(command("conflict"));
        var variants = List.of(new Command(2, "TEST_DELIVERY", "conflict", 1, "{\"value\":1}"),
                new Command(1, "OTHER_EVENT", "conflict", 1, "{\"value\":1}"),
                new Command(1, "TEST_DELIVERY", "conflict", 2, "{\"value\":1}"),
                new Command(1, "TEST_DELIVERY", "conflict", 1, "{\"value\":2}"));
        for (Command variant : variants) {
            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                businessEvent("must-rollback");
                store.enqueue(variant);
            })).isInstanceOf(OutboxStore.CommandConflictException.class);
        }
        assertThat(businessCount()).isZero();
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void arrayOrderAndLargeDecimalPrecisionAreNotLost() {
        enqueue(new Command(1, "TEST_DELIVERY", "array", 1, "{\"items\":[1,2]}"));
        assertThatThrownBy(() -> enqueue(new Command(1, "TEST_DELIVERY", "array", 1, "{\"items\":[2,1]}")))
                .isInstanceOf(OutboxStore.CommandConflictException.class);
        enqueue(new Command(1, "TEST_DELIVERY", "decimal", 1, "{\"number\":9007199254740993.0}"));
        assertThatThrownBy(() -> enqueue(new Command(1, "TEST_DELIVERY", "decimal", 1, "{\"number\":9007199254740992.0}")))
                .isInstanceOf(OutboxStore.CommandConflictException.class);
    }

    @Test
    void concurrentSameCommandCreatesExactlyOneTask() throws Exception {
        var ids = race(() -> enqueue(command("same")), () -> enqueue(command("same")));
        assertThat(ids.get(0)).isEqualTo(ids.get(1));
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void concurrentConflictingPayloadHasOneWinner() throws Exception {
        var outcomes = race(() -> enqueueOutcome(command("different")),
                () -> enqueueOutcome(new Command(1, "TEST_DELIVERY", "different", 1, "{\"value\":2}")));
        assertThat(outcomes).containsExactlyInAnyOrder("success", "conflict");
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void invalidAndAmbiguousPayloadsAreRejectedWithoutRetainingInput() {
        var values = List.of("[]", "null", "{", "{\"key\":1,\"key\":2}", "{} {}",
                "{\"value\":\"" + "x".repeat(65536) + "\"}",
                "{\"value\":".repeat(42) + "0" + "}".repeat(42), "{\"value\":\"\uD800\"}",
                "{\"value\":\"\\uD800\"}", "{\"\\uD800\":1}");
        for (String value : values) {
            assertThatThrownBy(() -> enqueue(new Command(1, "TEST_DELIVERY", "invalid", 1, value)))
                    .isInstanceOfSatisfying(IllegalArgumentException.class, error -> {
                        assertThat(error.getMessage()).isEqualTo("Invalid outbox command or business payload");
                        assertThat(error.getCause()).isNull();
                    });
        }
        assertThat(count()).isZero();
    }

    @Test
    void invalidMetadataCannotCreateTasks() {
        var invalid = List.of(new Command(0, "TEST_DELIVERY", "bad", 1, "{}"),
                new Command(1, "test-event", "bad", 1, "{}"),
                new Command(1, "TEST_DELIVERY", "bad key", 1, "{}"),
                new Command(1, "TEST_DELIVERY", "bad", -1, "{}"));
        for (Command value : invalid) {
            assertThatThrownBy(() -> enqueue(value)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> enqueue(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(count()).isZero();
    }

    @Test
    void parallelWorkersClaimDisjointBatches() throws Exception {
        for (int i = 0; i < 6; i++) enqueue(command("parallel-" + i));
        var batches = race(() -> store.claim(3), () -> store.claim(3));
        var all = new ArrayList<Lease>();
        batches.forEach(all::addAll);
        assertThat(all).hasSize(6).extracting(Lease::id).doesNotHaveDuplicates();
        assertThat(all).allSatisfy(lease -> assertThat(store.find(lease.commandId()).orElseThrow().status())
                .isEqualTo(Status.IN_FLIGHT));
        assertThat(store.claim(3)).isEmpty();
    }

    @Test
    void lockedRowIsSkippedRatherThanBlockingOtherDueWork() throws Exception {
        long lockedId = enqueue(command("locked"));
        enqueue(command("available-one"));
        enqueue(command("available-two"));
        var executor = Executors.newFixedThreadPool(2);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try {
            var locker = executor.submit(() -> transaction.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM integration_outbox WHERE id=? FOR UPDATE", Long.class, lockedId);
                locked.countDown();
                try {
                    if (!release.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("test lock timeout");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(interrupted);
                }
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            var worker = executor.submit(() -> store.claim(3));
            assertThat(worker.get(10, TimeUnit.SECONDS)).extracting(Lease::commandId)
                    .containsExactly("available-one", "available-two");
            release.countDown();
            locker.get(10, TimeUnit.SECONDS);
            assertThat(store.claim(1)).extracting(Lease::commandId).containsExactly("locked");
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void claimCommitsOwnershipDespiteAnOuterTransactionRollback() {
        enqueue(command("independent-claim"));
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            assertThat(store.claim(1)).hasSize(1);
            businessEvent("rolled-back");
            throw new IllegalStateException("outer rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(businessCount()).isZero();
        assertThat(store.find("independent-claim").orElseThrow().status()).isEqualTo(Status.IN_FLIGHT);
    }

    @Test
    void midBatchDatabaseFailureRollsBackAllEarlierClaims() {
        enqueue(command("batch-first"));
        enqueue(command("batch-second"));
        jdbc.execute("ALTER TABLE integration_outbox ADD CONSTRAINT chk_test_claim_failure "
                + "CHECK (command_id <> 'batch-second' OR status <> 'IN_FLIGHT')");
        assertThatThrownBy(() -> store.claim(2)).isInstanceOf(DataAccessException.class);
        for (String commandId : List.of("batch-first", "batch-second")) {
            var task = store.find(commandId).orElseThrow();
            assertThat(task.status()).isEqualTo(Status.READY);
            assertThat(task.attempts()).isZero();
            assertThat(task.leaseUntil()).isNull();
        }
    }

    @Test
    void leaseExpiresAtTheExactBoundaryAndCanBeReclaimed() {
        enqueue(command("expiry"));
        Lease first = store.claim(1).get(0);
        clock.set(first.until().minus(1, ChronoUnit.MICROS));
        assertThat(store.claim(1)).isEmpty();
        clock.set(first.until());
        assertThatThrownBy(() -> store.complete(first)).isInstanceOf(OutboxStore.StaleLeaseException.class);
        Lease next = store.claim(1).get(0);
        assertThat(next.id()).isEqualTo(first.id());
        assertThat(next.commandId()).isEqualTo(first.commandId());
        assertThat(next.attempt()).isEqualTo(2);
        assertThat(next.token()).isNotEqualTo(first.token());
    }

    @Test
    void oldWorkerCannotCompleteOrRescheduleANewLease() {
        enqueue(command("fencing"));
        Lease first = store.claim(1).get(0);
        clock.set(first.until());
        Lease second = store.claim(1).get(0);
        assertThatThrownBy(() -> store.complete(first)).isInstanceOf(OutboxStore.StaleLeaseException.class);
        assertThatThrownBy(() -> store.retry(first, FailureCategory.UNKNOWN, null))
                .isInstanceOf(OutboxStore.StaleLeaseException.class);
        assertThat(store.find("fencing").orElseThrow().attempts()).isEqualTo(2);
        store.complete(second);
        assertThat(store.find("fencing").orElseThrow().status()).isEqualTo(Status.SUCCEEDED);
        assertThat(store.claim(1)).isEmpty();
    }

    @Test
    void incorrectTokenWithCorrectIdAndAttemptCannotAcknowledge() {
        enqueue(command("wrong-token"));
        Lease real = store.claim(1).get(0);
        Lease forged = new Lease(real.id(), real.applicationId(), real.eventType(), real.commandId(),
                real.aggregateVersion(), real.payloadJson(), real.attempt(), UUID.randomUUID().toString(), real.until());
        assertThatThrownBy(() -> store.complete(forged)).isInstanceOf(OutboxStore.StaleLeaseException.class);
        assertThatThrownBy(() -> store.retry(forged, FailureCategory.TRANSPORT, null))
                .isInstanceOf(OutboxStore.StaleLeaseException.class);
        store.complete(real);
        assertThat(store.find(real.commandId()).orElseThrow().status()).isEqualTo(Status.SUCCEEDED);
    }

    @Test
    void lostLeaseRollsBackFutureBusinessConfirmationInTheSameTransaction() {
        enqueue(command("lost"));
        Lease first = store.claim(1).get(0);
        clock.set(first.until());
        Lease second = store.claim(1).get(0);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            businessEvent("must-rollback");
            store.complete(first);
        })).isInstanceOf(OutboxStore.StaleLeaseException.class);
        assertThat(businessCount()).isZero();
        store.complete(second);
    }

    @Test
    void retryBackoffUsesSameCommandAndContinuesAfterAttentionThreshold() {
        long id = enqueue(command("retry"));
        long[] delays = {1, 2, 4, 8, 16, 32, 64, 300, 300};
        for (int i = 0; i < delays.length; i++) {
            Lease lease = store.claim(1).get(0);
            assertThat(lease.id()).isEqualTo(id);
            assertThat(lease.attempt()).isEqualTo(i + 1);
            store.retry(lease, FailureCategory.TRANSPORT, null);
            var task = store.find("retry").orElseThrow();
            assertThat(task.nextRetryAt()).isEqualTo(clock.instant().plusSeconds(delays[i]));
            assertThat(task.attentionRequired()).isEqualTo(i >= 7);
            assertThat(task.lastError()).isEqualTo("TRANSPORT");
            assertThat(store.claim(1)).isEmpty();
            clock.set(task.nextRetryAt());
        }
        store.complete(store.claim(1).get(0));
        var completed = store.find("retry").orElseThrow();
        assertThat(completed.status()).isEqualTo(Status.SUCCEEDED);
        assertThat(completed.attentionRequired()).isFalse();
        assertThat(completed.lastError()).isNull();
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void minimumRetryDelayIsRespectedEvenBeyondLocalBackoffCap() {
        enqueue(command("throttled"));
        Lease lease = store.claim(1).get(0);
        store.retry(lease, FailureCategory.THROTTLED, Duration.ofMinutes(10));
        assertThat(store.find("throttled").orElseThrow().nextRetryAt()).isEqualTo(NOW.plusSeconds(600));
        clock.advance(Duration.ofSeconds(599));
        assertThat(store.claim(1)).isEmpty();
        clock.advance(Duration.ofSeconds(1));
        assertThat(store.claim(1)).hasSize(1);
    }

    @Test
    void invalidRetryParametersLeaveTheLeaseIntact() {
        enqueue(command("invalid-retry"));
        Lease lease = store.claim(1).get(0);
        assertThatThrownBy(() -> store.retry(lease, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.retry(lease, FailureCategory.UNKNOWN, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(store.find("invalid-retry").orElseThrow().status()).isEqualTo(Status.IN_FLIGHT);
        store.complete(lease);
    }

    @Test
    void recreatedServiceResumesPersistedLeaseWithoutInMemoryOwnership() throws Exception {
        enqueue(command("recreated"));
        Lease first = store.claim(1).get(0);
        clock.set(first.until());
        // A fresh service instance with explicit real transactions, not a second JVM restart claim.
        var recreated = new OutboxStore(jdbc, json, policy, context.getBeanProvider(Clock.class));
        var recovered = transaction.execute(status -> recreated.claim(1));
        assertThat(recovered).hasSize(1);
        Lease lease = recovered.get(0);
        assertThat(lease.commandId()).isEqualTo(first.commandId());
        assertThat(json.readTree(lease.payloadJson())).isEqualTo(json.readTree(first.payloadJson()));
        transaction.executeWithoutResult(status -> recreated.complete(lease));
        assertThat(store.find("recreated").orElseThrow().status()).isEqualTo(Status.SUCCEEDED);
    }

    @Test
    void onlyNeverClaimedTasksCanBeCancelled() {
        enqueue(command("cancelled"));
        assertThat(store.cancelUnsent("cancelled")).isTrue();
        assertThat(store.cancelUnsent("cancelled")).isTrue();
        assertThat(store.cancelUnsent("missing")).isFalse();
        enqueue(command("attempted"));
        Lease lease = store.claim(1).get(0);
        assertThat(store.cancelUnsent("attempted")).isFalse();
        store.retry(lease, FailureCategory.TRANSPORT, null);
        assertThat(store.cancelUnsent("attempted")).isFalse();
        assertThat(store.find("cancelled").orElseThrow().status()).isEqualTo(Status.CANCELLED);
    }

    @Test
    void cancellationAndClaimHaveOnlyOneWinner() throws Exception {
        enqueue(command("cancel-race"));
        var outcomes = race(() -> store.cancelUnsent("cancel-race") ? "cancelled" : "not-cancelled",
                () -> store.claim(1).isEmpty() ? "not-claimed" : "claimed");
        var state = store.find("cancel-race").orElseThrow().status();
        if (state == Status.CANCELLED) {
            assertThat(outcomes).containsExactly("cancelled", "not-claimed");
        } else {
            assertThat(state).isEqualTo(Status.IN_FLIGHT);
            assertThat(outcomes).containsExactly("not-cancelled", "claimed");
        }
    }

    @Test
    void batchBoundsAndStableReadyOrderAreEnforced() {
        for (int i = 0; i < 3; i++) enqueue(command("ordered-" + i));
        assertThatThrownBy(() -> store.claim(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.claim(101)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.claim(2)).extracting(Lease::commandId).containsExactly("ordered-0", "ordered-1");
        assertThat(store.claim(2)).extracting(Lease::commandId).containsExactly("ordered-2");
    }

    @Test
    void metadataAndObjectSummariesExcludeBusinessPayloadAndLeaseToken() throws Exception {
        var command = new Command(1, "TEST_DELIVERY", "safe-view", 1, "{\"purpose\":\"private-business-detail\"}");
        enqueue(command);
        Lease lease = store.claim(1).get(0);
        assertThat(command.toString()).doesNotContain("private-business-detail");
        assertThat(lease.toString()).doesNotContain("private-business-detail", lease.token());
        assertThat(json.writeValueAsString(store.find("safe-view").orElseThrow()))
                .doesNotContain("private-business-detail", lease.token(), "payloadJson", "payload_hash");
    }

    @Test
    void mysqlRejectsInvalidLeaseStateAndUnknownErrorCategory() {
        long id = enqueue(command("constraints"));
        assertThatThrownBy(() -> jdbc.update("UPDATE integration_outbox SET status='IN_FLIGHT' WHERE id=?", id))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE integration_outbox SET last_error='raw-secret-text' WHERE id=?", id))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE integration_outbox SET status='ready' WHERE id=?", id))
                .isInstanceOf(DataAccessException.class);
        assertThat(store.find("constraints").orElseThrow().status()).isEqualTo(Status.READY);
    }

    @Test
    void successfulTasksAreNotResurrectedByDuplicateEnqueue() {
        long id = enqueue(command("done"));
        store.complete(store.claim(1).get(0));
        clock.advance(Duration.ofDays(1));
        assertThat(enqueue(command("done"))).isEqualTo(id);
        assertThat(store.find("done").orElseThrow().status()).isEqualTo(Status.SUCCEEDED);
        assertThat(store.claim(1)).isEmpty();
    }

    @Test
    void subMicrosecondClockPrecisionIsConsistentAtTheLeaseBoundary() {
        clock.set(NOW.plusNanos(789));
        enqueue(command("precision"));
        Lease lease = store.claim(1).get(0);
        assertThat(lease.until()).isEqualTo(NOW.plus(policy.leaseDuration()));
        clock.set(lease.until().minusNanos(1));
        store.complete(lease);
        assertThat(store.find("precision").orElseThrow().status()).isEqualTo(Status.SUCCEEDED);
    }

    private Command command(String id) { return new Command(1, "TEST_DELIVERY", id, 1, "{\"value\":1}"); }
    private long enqueue(Command command) { return transaction.execute(status -> store.enqueue(command)); }
    private long count() { return jdbc.queryForObject("SELECT COUNT(*) FROM integration_outbox", Long.class); }
    private long businessCount() { return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Long.class); }
    private void businessEvent(String action) {
        jdbc.update("INSERT INTO audit_log(operator_id,action,resource_type) VALUES('test-fixture',?,'outbox-test')", action);
    }
    private String enqueueOutcome(Command command) {
        try { enqueue(command); return "success"; }
        catch (OutboxStore.CommandConflictException conflict) { return "conflict"; }
    }

    private <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            Callable<T> a = () -> { ready.countDown(); start.await(); return first.call(); };
            Callable<T> b = () -> { ready.countDown(); start.await(); return second.call(); };
            var one = executor.submit(a);
            var two = executor.submit(b);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return List.of(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }
}
