package edu.fudan.campus.classroom.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** M2-private storage, not a transport worker or an application approval service. */
@Service
public class OutboxStore {
    private static final ZoneId DATABASE_ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate jdbc;
    private final OutboxPayload payloads;
    private final OutboxPolicy policy;
    private final Clock clock;

    public OutboxStore(JdbcTemplate jdbc, ObjectMapper json, OutboxPolicy policy, ObjectProvider<Clock> clocks) {
        this.jdbc = jdbc;
        this.payloads = new OutboxPayload(json);
        this.policy = policy;
        this.clock = clocks.getIfAvailable(() -> Clock.system(DATABASE_ZONE));
    }

    /** Must join the caller's business transaction, never silently creates a separate one. */
    @Transactional(propagation = Propagation.MANDATORY)
    public long enqueue(Command command) {
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Outbox enqueue requires a write transaction");
        }
        var encoded = payloads.encode(command);
        LocalDateTime now = dbTime(now());
        jdbc.update("""
                INSERT INTO integration_outbox(application_id,event_type,command_id,aggregate_version,payload,
                  payload_hash,status,attempts,next_retry_at,attention_required,created_at,updated_at)
                VALUES(?,?,?,?,?,?,'READY',0,?,FALSE,?,?)
                ON DUPLICATE KEY UPDATE command_id=integration_outbox.command_id
                """, command.applicationId(), command.eventType(), command.commandId(), command.aggregateVersion(),
                encoded.json(), encoded.hash(), now, now, now);
        var existing = jdbc.queryForObject("SELECT id,payload_hash FROM integration_outbox WHERE command_id=? FOR UPDATE",
                (rs, row) -> new Existing(rs.getLong("id"), rs.getBytes("payload_hash")), command.commandId());
        if (existing == null || !MessageDigest.isEqual(existing.hash(), encoded.hash())) {
            throw new CommandConflictException();
        }
        return existing.id();
    }

    /** Commits ownership before returning; callers must perform network I/O afterwards. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public List<Lease> claim(int limit) {
        if (limit < 1 || limit > policy.maxBatchSize()) {
            throw new IllegalArgumentException("Invalid outbox claim size");
        }
        Instant now = now();
        List<ClaimRow> candidates = jdbc.query("""
                SELECT id,application_id,event_type,command_id,aggregate_version,payload,attempts
                FROM integration_outbox FORCE INDEX (idx_outbox_due)
                WHERE status IN ('READY','IN_FLIGHT') AND next_retry_at<=?
                ORDER BY next_retry_at,id LIMIT ? FOR UPDATE SKIP LOCKED
                """, (rs, row) -> new ClaimRow(rs.getLong("id"), rs.getLong("application_id"),
                rs.getString("event_type"), rs.getString("command_id"), rs.getLong("aggregate_version"),
                rs.getString("payload"), rs.getInt("attempts")), dbTime(now), limit);
        List<Lease> leases = new ArrayList<>();
        Instant until = now.plus(policy.leaseDuration()).truncatedTo(ChronoUnit.MICROS);
        for (ClaimRow candidate : candidates) {
            String token = UUID.randomUUID().toString();
            int attempt = candidate.attempts() == Integer.MAX_VALUE ? Integer.MAX_VALUE : candidate.attempts() + 1;
            jdbc.update("""
                    UPDATE integration_outbox SET status='IN_FLIGHT',lease_token=?,lease_until=?,next_retry_at=?,
                      attempts=?,updated_at=? WHERE id=?
                    """, token, dbTime(until), dbTime(until), attempt, dbTime(now), candidate.id());
            leases.add(new Lease(candidate.id(), candidate.applicationId(), candidate.eventType(), candidate.commandId(),
                    candidate.version(), candidate.payload(), attempt, token, until));
        }
        return List.copyOf(leases);
    }

    /** Join a future business-result transaction; stale ownership must roll that transaction back. */
    @Transactional
    public void complete(Lease lease) {
        requireLease(lease);
        LocalDateTime now = dbTime(now());
        int changed = jdbc.update("""
                UPDATE integration_outbox SET status='SUCCEEDED',lease_token=NULL,lease_until=NULL,next_retry_at=NULL,
                  attention_required=FALSE,last_error=NULL,updated_at=?
                WHERE id=? AND status='IN_FLIGHT' AND lease_token=? AND attempts=? AND lease_until>?
                """, now, lease.id(), lease.token(), lease.attempt(), now);
        requireOwned(changed);
    }

    /** Safe error category only. No exception strings, credentials or response bodies are persisted. */
    @Transactional
    public void retry(Lease lease, FailureCategory category, Duration minimumDelay) {
        requireLease(lease);
        if (category == null) {
            throw new IllegalArgumentException("Missing outbox failure category");
        }
        Instant now = now();
        Instant next = now.plus(policy.retryDelay(lease.attempt(), minimumDelay)).truncatedTo(ChronoUnit.MICROS);
        int changed = jdbc.update("""
                UPDATE integration_outbox SET status='READY',lease_token=NULL,lease_until=NULL,next_retry_at=?,
                  attention_required=?,last_error=?,updated_at=?
                WHERE id=? AND status='IN_FLIGHT' AND lease_token=? AND attempts=? AND lease_until>?
                """, dbTime(next), lease.attempt() >= policy.attentionAfter(), category.name(), dbTime(now),
                lease.id(), lease.token(), lease.attempt(), dbTime(now));
        requireOwned(changed);
    }

    /** Only never-claimed work can be safely cancelled without a remote release protocol. */
    @Transactional
    public boolean cancelUnsent(String commandId) {
        requireCommandId(commandId);
        int changed = jdbc.update("""
                UPDATE integration_outbox SET status='CANCELLED',next_retry_at=NULL,updated_at=?
                WHERE command_id=? AND status='READY' AND attempts=0
                """, dbTime(now()), commandId);
        if (changed == 1) {
            return true;
        }
        return find(commandId).filter(task -> task.status() == Status.CANCELLED).isPresent();
    }

    @Transactional(readOnly = true)
    public Optional<TaskSnapshot> find(String commandId) {
        requireCommandId(commandId);
        return jdbc.query("""
                SELECT id,application_id,event_type,command_id,aggregate_version,status,attempts,
                  next_retry_at,lease_until,attention_required,last_error,created_at,updated_at
                FROM integration_outbox WHERE command_id=?
                """, (rs, row) -> new TaskSnapshot(rs.getLong("id"), rs.getLong("application_id"),
                rs.getString("event_type"), rs.getString("command_id"), rs.getLong("aggregate_version"),
                Status.valueOf(rs.getString("status")), rs.getInt("attempts"), instant(rs, "next_retry_at"),
                instant(rs, "lease_until"), rs.getBoolean("attention_required"), rs.getString("last_error"),
                instant(rs, "created_at"), instant(rs, "updated_at")), commandId).stream().findFirst();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static LocalDateTime dbTime(Instant value) {
        LocalDateTime result = LocalDateTime.ofInstant(value, DATABASE_ZONE);
        if (result.getYear() < 1000 || result.getYear() > 9999) {
            throw new IllegalArgumentException("Outbox time exceeds database range");
        }
        return result;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.atZone(DATABASE_ZONE).toInstant();
    }

    private static void requireCommandId(String value) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}")) {
            throw new IllegalArgumentException("Invalid outbox command ID");
        }
    }

    private static void requireLease(Lease value) {
        if (value == null || value.id() <= 0 || value.attempt() < 1 || value.token() == null
                || !value.token().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new IllegalArgumentException("Invalid outbox lease handle");
        }
    }

    private static void requireOwned(int changed) {
        if (changed != 1) {
            throw new StaleLeaseException();
        }
    }

    public enum Status { READY, IN_FLIGHT, SUCCEEDED, CANCELLED }
    public enum FailureCategory { TRANSPORT, REMOTE_UNAVAILABLE, THROTTLED, AUTHENTICATION, UNKNOWN }

    public record Command(long applicationId, String eventType, String commandId, long aggregateVersion, String payloadJson) {
        @Override public String toString() { return "OutboxCommand[type=" + eventType + "]"; }
    }

    public record Lease(long id, long applicationId, String eventType, String commandId, long aggregateVersion,
                        String payloadJson, int attempt, String token, Instant until) {
        @Override public String toString() { return "OutboxLease[id=" + id + ",attempt=" + attempt + "]"; }
    }

    public record TaskSnapshot(long id, long applicationId, String eventType, String commandId, long aggregateVersion,
                               Status status, int attempts, Instant nextRetryAt, Instant leaseUntil,
                               boolean attentionRequired, String lastError, Instant createdAt, Instant updatedAt) { }

    public static class CommandConflictException extends RuntimeException {
        public CommandConflictException() { super("Outbox command conflicts with an existing command"); }
    }

    public static class StaleLeaseException extends RuntimeException {
        public StaleLeaseException() { super("Outbox lease is expired or no longer owned"); }
    }

    private record Existing(long id, byte[] hash) { }
    private record ClaimRow(long id, long applicationId, String eventType, String commandId, long version,
                             String payload, int attempts) { }
}
