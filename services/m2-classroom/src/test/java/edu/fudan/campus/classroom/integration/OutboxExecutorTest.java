package edu.fudan.campus.classroom.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import edu.fudan.campus.classroom.integration.OutboxExecutor.Acknowledged;
import edu.fudan.campus.classroom.integration.OutboxExecutor.Outcome;
import edu.fudan.campus.classroom.integration.OutboxExecutor.Retry;
import edu.fudan.campus.classroom.integration.OutboxStore.Command;
import edu.fudan.campus.classroom.integration.OutboxStore.FailureCategory;
import edu.fudan.campus.classroom.integration.OutboxStore.Lease;
import edu.fudan.campus.classroom.integration.OutboxStore.Status;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Explicit Spring proxies, committed real MySQL transactions, and a deliberately terminated child JVM. */
@Testcontainers
class OutboxExecutorTest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("campus_m2").withUsername("executor_test")
            .withPassword(UUID.randomUUID().toString());
    static final Instant NOW = Instant.parse("2026-11-03T02:00:00.123456Z");
    static final Duration LEASE = Duration.ofSeconds(30);
    AnnotationConfigApplicationContext context;
    MutableClock clock;
    JdbcTemplate jdbc;
    OutboxStore store;
    OutboxExecutor executor;
    TransactionTemplate transaction;

    @TestConfiguration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Transactions { }

    @BeforeEach
    void openIsolatedDatabase() {
        clock = new MutableClock(NOW);
        context = openContext(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword(), clock);
        jdbc = context.getBean(JdbcTemplate.class);
        Flyway flyway = Flyway.configure().dataSource(context.getBean(HikariDataSource.class))
                .locations("classpath:db/migration").cleanDisabled(false).load();
        flyway.clean();
        flyway.migrate();
        store = context.getBean(OutboxStore.class);
        executor = context.getBean(OutboxExecutor.class);
        transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
    }

    @AfterEach
    void closeContext() {
        if (context != null) {
            context.close();
        }
    }

    static AnnotationConfigApplicationContext openContext(String url, String user, String password, Clock clock) {
        var context = new AnnotationConfigApplicationContext();
        context.register(Transactions.class);
        context.registerBean(HikariDataSource.class, () -> {
            var config = new HikariConfig();
            config.setJdbcUrl(url);
            config.setUsername(user);
            config.setPassword(password);
            config.setMaximumPoolSize(6);
            config.setConnectionTimeout(3000);
            return new HikariDataSource(config);
        });
        context.registerBean(JdbcTemplate.class, () -> new JdbcTemplate(context.getBean(HikariDataSource.class)));
        context.registerBean(PlatformTransactionManager.class,
                () -> new DataSourceTransactionManager(context.getBean(HikariDataSource.class)));
        context.registerBean(ObjectMapper.class, () -> new ObjectMapper());
        context.registerBean(Clock.class, () -> clock);
        context.registerBean(OutboxPolicy.class,
                () -> new OutboxPolicy(LEASE, Duration.ofSeconds(1), Duration.ofSeconds(300), 8, 100));
        context.register(OutboxStore.class, OutboxExecutor.class);
        context.refresh();
        return context;
    }

    @Test
    void emptyQueueDoesNotInvokeDelivery() {
        assertThat(executor.runOnce(lease -> { throw new AssertionError("No delivery expected"); }))
                .isEqualTo(Outcome.EMPTY);
    }

    @Test
    void oneInvocationClaimsOnlyOneTaskAndSendsOutsideTransactions() {
        enqueue("first");
        enqueue("second");
        assertThat(executor.runOnce(lease -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
            // This separate connection sees the already committed lease.
            assertThat(store.find("first").orElseThrow().status()).isEqualTo(Status.IN_FLIGHT);
            return new Acknowledged(() -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                assertThat(store.find("first").orElseThrow().status()).isEqualTo(Status.SUCCEEDED);
                businessResult("first");
            });
        })).isEqualTo(Outcome.ACKNOWLEDGED);
        assertThat(store.find("first").orElseThrow().status()).isEqualTo(Status.SUCCEEDED);
        assertThat(store.find("second").orElseThrow().attempts()).isZero();
        assertThat(businessCount()).isEqualTo(1);
    }

    @Test
    void outerTransactionsAndSynchronizationAreRejectedBeforeClaiming() {
        enqueue("ambient");
        var calls = new AtomicInteger();
        OutboxExecutor.Delivery delivery = lease -> {
            calls.incrementAndGet();
            return ack();
        };
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> executor.runOnce(delivery)))
                .isInstanceOf(IllegalStateException.class);
        transaction.setReadOnly(true);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> executor.runOnce(delivery)))
                .isInstanceOf(IllegalStateException.class);
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThatThrownBy(() -> executor.runOnce(delivery)).isInstanceOf(IllegalStateException.class);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertThat(calls).hasValue(0);
        assertThat(store.find("ambient").orElseThrow().attempts()).isZero();
    }

    @Test
    void retryHonorsMinimumDelayAndKeepsOriginalCommand() {
        enqueue("retry");
        var seen = new AtomicReference<Lease>();
        assertThat(executor.runOnce(lease -> {
            seen.set(lease);
            return new Retry(FailureCategory.THROTTLED, Duration.ofSeconds(12));
        })).isEqualTo(Outcome.RETRY_SCHEDULED);
        var task = store.find("retry").orElseThrow();
        assertThat(task.status()).isEqualTo(Status.READY);
        assertThat(task.nextRetryAt()).isEqualTo(NOW.plusSeconds(12));
        assertThat(task.lastError()).isEqualTo("THROTTLED");
        assertThat(executor.runOnce(lease -> { throw new AssertionError("Too early"); })).isEqualTo(Outcome.EMPTY);
        clock.set(NOW.plusSeconds(12));
        assertThat(executor.runOnce(lease -> {
            assertThat(lease.commandId()).isEqualTo(seen.get().commandId());
            assertThat(lease.id()).isEqualTo(seen.get().id());
            assertThat(lease.payloadJson()).isEqualTo(seen.get().payloadJson());
            assertThat(lease.aggregateVersion()).isEqualTo(seen.get().aggregateVersion());
            assertThat(lease.token()).isNotEqualTo(seen.get().token());
            assertThat(lease.attempt()).isEqualTo(2);
            return ack();
        })).isEqualTo(Outcome.ACKNOWLEDGED);
    }

    @Test
    void deliveryExceptionOnlyPersistsUnknownCategory() {
        enqueue("sensitive-error");
        assertThat(executor.runOnce(lease -> {
            throw new Exception("password=DO_NOT_PERSIST token=DO_NOT_PERSIST");
        })).isEqualTo(Outcome.RETRY_SCHEDULED);
        var task = store.find("sensitive-error").orElseThrow();
        assertThat(task.lastError()).isEqualTo("UNKNOWN");
        assertThat(task.toString()).doesNotContain("DO_NOT_PERSIST");
        assertThat(businessCount()).isZero();
    }

    @Test
    void interruptedDeliveryPreservesTheWorkersInterruptSignal() {
        enqueue("interrupted");
        Outcome outcome;
        try {
            outcome = executor.runOnce(lease -> { throw new InterruptedException("Stop worker"); });
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        // A JDBC driver may decline an interrupted write; either path keeps the task recoverable.
        assertThat(outcome).isIn(Outcome.RETRY_SCHEDULED, Outcome.STORE_UNAVAILABLE);
        assertThat(store.find("interrupted").orElseThrow().status()).isIn(Status.READY, Status.IN_FLIGHT);
    }

    @Test
    void missingOrInvalidDeliveryResultIsRetriedRatherThanAcknowledged() {
        enqueue("null-result");
        assertThat(executor.runOnce(lease -> null)).isEqualTo(Outcome.RETRY_SCHEDULED);
        enqueue("invalid-result");
        assertThat(executor.runOnce(lease -> new Retry(null, Duration.ZERO)))
                .isEqualTo(Outcome.RETRY_SCHEDULED);
        assertThat(store.find("null-result").orElseThrow().lastError()).isEqualTo("UNKNOWN");
        assertThat(store.find("invalid-result").orElseThrow().lastError()).isEqualTo("UNKNOWN");
        assertThatThrownBy(() -> new Retry(FailureCategory.TRANSPORT, Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Retry(FailureCategory.TRANSPORT, Duration.ofDays(366)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Acknowledged(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void callbackFailureRollsBackItsWritesAndAcknowledgementThenRetries() {
        enqueue("callback");
        assertThat(executor.runOnce(lease -> new Acknowledged(() -> {
            businessResult("must-rollback");
            throw new IllegalStateException("private detail must not survive");
        }))).isEqualTo(Outcome.RETRY_SCHEDULED);
        assertThat(businessCount()).isZero();
        var task = store.find("callback").orElseThrow();
        assertThat(task.status()).isEqualTo(Status.READY);
        assertThat(task.lastError()).isEqualTo("UNKNOWN");
        clock.set(task.nextRetryAt());
        assertThat(executor.runOnce(lease -> new Acknowledged(() -> businessResult("committed"))))
                .isEqualTo(Outcome.ACKNOWLEDGED);
        assertThat(businessCount()).isEqualTo(1);
        assertThat(store.find("callback").orElseThrow().attempts()).isEqualTo(2);
    }

    @Test
    void databaseFailureDuringLocalResultAlsoRollsBackTaskCompletion() {
        enqueue("database-callback");
        assertThat(executor.runOnce(lease -> new Acknowledged(() -> {
            businessResult("must-rollback");
            jdbc.update("INSERT INTO audit_log(operator_id,action) VALUES(NULL,'invalid')");
        }))).isEqualTo(Outcome.RETRY_SCHEDULED);
        assertThat(businessCount()).isZero();
        assertThat(store.find("database-callback").orElseThrow().status()).isEqualTo(Status.READY);
    }

    @Test
    void failedCompletionDoesNotRunCallbackAndSchedulesOriginalTask() {
        enqueue("completion-failure");
        jdbc.execute("ALTER TABLE integration_outbox ADD CONSTRAINT executor_inject_complete "
                + "CHECK (command_id <> 'completion-failure' OR status <> 'SUCCEEDED')");
        var calls = new AtomicInteger();
        assertThat(executor.runOnce(lease -> new Acknowledged(calls::incrementAndGet)))
                .isEqualTo(Outcome.RETRY_SCHEDULED);
        assertThat(calls).hasValue(0);
        assertThat(store.find("completion-failure").orElseThrow().status()).isEqualTo(Status.READY);
    }

    @Test
    void failedRetryWriteLeavesLeaseDurableAndRecoverable() {
        enqueue("retry-failure");
        jdbc.execute("ALTER TABLE integration_outbox ADD CONSTRAINT executor_inject_retry "
                + "CHECK (command_id <> 'retry-failure' OR status <> 'READY' OR attempts=0)");
        assertThat(executor.runOnce(lease -> new Retry(FailureCategory.TRANSPORT, null)))
                .isEqualTo(Outcome.STORE_UNAVAILABLE);
        var task = store.find("retry-failure").orElseThrow();
        assertThat(task.status()).isEqualTo(Status.IN_FLIGHT);
        clock.set(task.leaseUntil());
        assertThat(executor.runOnce(lease -> ack())).isEqualTo(Outcome.ACKNOWLEDGED);
        assertThat(store.find("retry-failure").orElseThrow().attempts()).isEqualTo(2);
    }

    @Test
    void expiredAcknowledgementCannotRunBusinessCallback() {
        enqueue("expired");
        var callbacks = new AtomicInteger();
        assertThat(executor.runOnce(lease -> {
            clock.set(lease.until());
            return new Acknowledged(callbacks::incrementAndGet);
        })).isEqualTo(Outcome.LEASE_LOST);
        assertThat(callbacks).hasValue(0);
        assertThat(store.find("expired").orElseThrow().status()).isEqualTo(Status.IN_FLIGHT);
        assertThat(executor.runOnce(lease -> ack())).isEqualTo(Outcome.ACKNOWLEDGED);
    }

    @Test
    void replacementLeaseRejectsLateSuccessAndFailureFromOldWorker() {
        enqueue("late-success");
        var replacement = new AtomicReference<Lease>();
        assertThat(executor.runOnce(lease -> {
            clock.set(lease.until());
            replacement.set(store.claim(1).get(0));
            return new Acknowledged(() -> { throw new AssertionError("Stale callback must not run"); });
        })).isEqualTo(Outcome.LEASE_LOST);
        store.complete(replacement.get());
        enqueue("late-failure");
        assertThat(executor.runOnce(lease -> {
            clock.set(lease.until());
            replacement.set(store.claim(1).get(0));
            return new Retry(FailureCategory.TRANSPORT, null);
        })).isEqualTo(Outcome.LEASE_LOST);
        var task = store.find("late-failure").orElseThrow();
        assertThat(task.status()).isEqualTo(Status.IN_FLIGHT);
        assertThat(task.attempts()).isEqualTo(2);
        assertThat(task.lastError()).isNull();
        store.complete(replacement.get());
    }

    @Test
    void parallelExecutorsDeliverDifferentTasksWithoutHoldingClaimLocks() throws Exception {
        enqueue("parallel-a");
        enqueue("parallel-b");
        var delivering = new CountDownLatch(2);
        var seen = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        OutboxExecutor.Delivery delivery = lease -> {
            assertThat(seen.add(lease.commandId())).isTrue();
            delivering.countDown();
            assertThat(delivering.await(10, TimeUnit.SECONDS)).isTrue();
            return new Acknowledged(() -> businessResult(lease.commandId()));
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> executor.runOnce(delivery));
            var second = pool.submit(() -> executor.runOnce(delivery));
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsOnly(Outcome.ACKNOWLEDGED);
            assertThat(seen).containsExactlyInAnyOrder("parallel-a", "parallel-b");
            assertThat(businessCount()).isEqualTo(2);
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void fatalErrorLeavesClaimForRecoveryRatherThanSilentlyAcknowledging() {
        enqueue("fatal");
        assertThatThrownBy(() -> executor.runOnce(lease -> { throw new AssertionError("Simulated fatal error"); }))
                .isInstanceOf(AssertionError.class);
        var task = store.find("fatal").orElseThrow();
        assertThat(task.status()).isEqualTo(Status.IN_FLIGHT);
        clock.set(task.leaseUntil());
        assertThat(executor.runOnce(lease -> ack())).isEqualTo(Outcome.ACKNOWLEDGED);
    }

    @Test
    void failedClaimDoesNotInvokeDeliveryOrLoseReadyTask() {
        enqueue("claim-failure");
        jdbc.execute("ALTER TABLE integration_outbox ADD CONSTRAINT executor_inject_claim "
                + "CHECK (command_id <> 'claim-failure' OR status <> 'IN_FLIGHT')");
        assertThat(executor.runOnce(lease -> { throw new AssertionError("Claim failed"); }))
                .isEqualTo(Outcome.STORE_UNAVAILABLE);
        assertThat(store.find("claim-failure").orElseThrow().attempts()).isZero();
        jdbc.execute("ALTER TABLE integration_outbox DROP CHECK executor_inject_claim");
        assertThat(executor.runOnce(lease -> ack())).isEqualTo(Outcome.ACKNOWLEDGED);
    }

    @Test
    void killedChildJvmKeepsCommittedLeaseAndParentRecoversSameCommand() throws Exception {
        enqueue("process-crash");
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", classpath, CrashChild.class.getName())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            var properties = new Properties();
            properties.setProperty("url", MYSQL.getJdbcUrl());
            properties.setProperty("user", MYSQL.getUsername());
            properties.setProperty("password", MYSQL.getPassword());
            try (var input = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)) {
                properties.store(input, null);
            }
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).isEqualTo(24);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
            }
        }
        var claimed = store.find("process-crash").orElseThrow();
        assertThat(claimed.status()).isEqualTo(Status.IN_FLIGHT);
        assertThat(claimed.attempts()).isEqualTo(1);
        assertThat(executor.runOnce(lease -> { throw new AssertionError("Lease still owned by exited JVM"); }))
                .isEqualTo(Outcome.EMPTY);
        clock.set(claimed.leaseUntil());
        assertThat(executor.runOnce(lease -> {
            assertThat(lease.commandId()).isEqualTo("process-crash");
            assertThat(lease.id()).isEqualTo(claimed.id());
            assertThat(lease.aggregateVersion()).isEqualTo(1);
            assertThat(lease.attempt()).isEqualTo(2);
            assertThat(lease.payloadJson()).contains("value");
            return new Acknowledged(() -> businessResult("recovered"));
        })).isEqualTo(Outcome.ACKNOWLEDGED);
        assertThat(businessCount()).isEqualTo(1);
        assertThat(store.find("process-crash").orElseThrow().status()).isEqualTo(Status.SUCCEEDED);
    }

    /** Spawned only by this test. Halt bypasses Spring/Hikari shutdown hooks like a process crash. */
    public static class CrashChild {
        public static void main(String[] args) throws Exception {
            var properties = new Properties();
            properties.load(new StringReader(new String(System.in.readAllBytes(), StandardCharsets.UTF_8)));
            try (var context = openContext(properties.getProperty("url"), properties.getProperty("user"),
                    properties.getProperty("password"), Clock.fixed(NOW, ZoneOffset.UTC))) {
                context.getBean(OutboxExecutor.class).runOnce(lease -> {
                    Runtime.getRuntime().halt(24);
                    throw new AssertionError("Unreachable");
                });
                throw new IllegalStateException("Child did not enter delivery");
            }
        }
    }

    @Test
    void nullDeliveryIsRejectedBeforeTaskIsClaimed() {
        enqueue("null-delivery");
        assertThatThrownBy(() -> executor.runOnce(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(store.find("null-delivery").orElseThrow().attempts()).isZero();
    }

    private void enqueue(String key) {
        transaction.executeWithoutResult(status -> store.enqueue(new Command(1, "TEST_DELIVERY", key, 1, "{\"value\":1}")));
    }

    private static Acknowledged ack() { return new Acknowledged(() -> { }); }

    private void businessResult(String value) {
        jdbc.update("INSERT INTO audit_log(operator_id,action) VALUES('executor-fixture',?)", value);
    }

    private int businessCount() { return jdbc.queryForObject("SELECT COUNT(*) FROM audit_log", Integer.class); }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;
        MutableClock(Instant initial) { current = new AtomicReference<>(initial); }
        void set(Instant value) { current.set(value); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return current.get(); }
    }
}
