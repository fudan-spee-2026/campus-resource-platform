package edu.fudan.campus.classroom.integration;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.Objects;

/**
 * M2-private, explicitly constructed one-task executor. No scheduler or production transport is registered.
 * Delivery may be repeated after a crash: the receiver must deduplicate the original command ID.
 */
public final class OutboxExecutor {
    private final OutboxStore store;
    private final TransactionTemplate resultTransaction;

    public OutboxExecutor(OutboxStore store, PlatformTransactionManager transactionManager) {
        this.store = Objects.requireNonNull(store);
        resultTransaction = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        resultTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        resultTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** Call only outside a transaction. Operational failures return finite, non-sensitive outcomes. */
    public Outcome runOnce(Delivery delivery) {
        if (delivery == null) {
            throw new IllegalArgumentException("Missing outbox delivery");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Outbox execution requires a non-transactional caller");
        }
        final OutboxStore.Lease lease;
        try {
            var leases = store.claim(1);
            if (leases.isEmpty()) {
                return Outcome.EMPTY;
            }
            lease = leases.get(0);
        } catch (RuntimeException failure) {
            return Outcome.STORE_UNAVAILABLE;
        }

        final DeliveryResult result;
        try {
            result = delivery.deliver(lease);
            if (result == null) {
                throw new IllegalStateException("Missing delivery result");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return retry(lease, OutboxStore.FailureCategory.UNKNOWN, null);
        } catch (Exception failure) {
            return retry(lease, OutboxStore.FailureCategory.UNKNOWN, null);
        }

        if (result instanceof Retry retry) {
            return retry(lease, retry.category(), retry.minimumDelay());
        }
        var acknowledged = (Acknowledged) result;
        try {
            resultTransaction.executeWithoutResult(status -> {
                // Fence before local side effects; failure of either operation rolls back both.
                store.complete(lease);
                acknowledged.localCommit().apply();
            });
            return Outcome.ACKNOWLEDGED;
        } catch (OutboxStore.StaleLeaseException stale) {
            return Outcome.LEASE_LOST;
        } catch (RuntimeException failure) {
            return retry(lease, OutboxStore.FailureCategory.UNKNOWN, null);
        }
    }

    private Outcome retry(OutboxStore.Lease lease, OutboxStore.FailureCategory category, Duration minimumDelay) {
        try {
            store.retry(lease, category, minimumDelay);
            return Outcome.RETRY_SCHEDULED;
        } catch (OutboxStore.StaleLeaseException stale) {
            return Outcome.LEASE_LOST;
        } catch (RuntimeException failure) {
            // Keep the persisted IN_FLIGHT lease recoverable; do not silently mark success or drop it.
            return Outcome.STORE_UNAVAILABLE;
        }
    }

    public enum Outcome { EMPTY, ACKNOWLEDGED, RETRY_SCHEDULED, LEASE_LOST, STORE_UNAVAILABLE }

    @FunctionalInterface
    public interface Delivery {
        /** Runs outside a DB transaction. A future adapter must classify its own protocol responses. */
        DeliveryResult deliver(OutboxStore.Lease lease) throws Exception;
    }

    @FunctionalInterface
    public interface LocalCommit {
        /** Only same-database transactional work; no HTTP, asynchronous work or external side effects. */
        void apply();
    }

    public sealed interface DeliveryResult permits Acknowledged, Retry { }

    public record Acknowledged(LocalCommit localCommit) implements DeliveryResult {
        public Acknowledged {
            if (localCommit == null) {
                throw new IllegalArgumentException("Missing local result action");
            }
        }

        @Override public String toString() { return "OutboxAcknowledged"; }
    }

    public record Retry(OutboxStore.FailureCategory category, Duration minimumDelay) implements DeliveryResult {
        public Retry {
            if (category == null || (minimumDelay != null && (minimumDelay.isNegative()
                    || minimumDelay.compareTo(Duration.ofDays(365)) > 0))) {
                throw new IllegalArgumentException("Invalid delivery retry");
            }
        }
    }
}
