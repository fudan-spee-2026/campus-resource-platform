package edu.fudan.campus.classroom.audit;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Explicit scalar projection, not a general argument serializer or a logging sink. */
public final class SafeAuditSummary {
    private static final Set<String> STATES = Set.of("ACTIVE", "DISABLED", "PENDING_L1", "PENDING_L2",
            "CONFIRMING", "APPROVED", "REJECTED", "CANCELLED", "EXPIRED", "CONFLICT");
    private final Clock clock;

    public SafeAuditSummary(Clock clock) { this.clock = Objects.requireNonNull(clock, "clock"); }

    public Summary create(OperationActor actor, Action action, long resourceId, Outcome outcome,
                          Reason reason, UUID traceId, Map<String, ?> facts) {
        if (actor == null || action == null || resourceId <= 0 || outcome == null || reason == null
                || traceId == null || reason.outcome != outcome
                || (actor.kind() == OperationActor.Kind.ANONYMOUS
                    && (outcome != Outcome.DENIED || reason != Reason.UNAUTHENTICATED))) {
            throw invalid();
        }
        ObjectNode allowed = JsonNodeFactory.instance.objectNode();
        if (facts != null) {
            copyCount(facts, allowed, "affectedCount", 1000);
            copyCount(facts, allowed, "previousVersion", Long.MAX_VALUE);
            copyCount(facts, allowed, "currentVersion", Long.MAX_VALUE);
            copyState(facts, allowed, "fromStatus");
            copyState(facts, allowed, "toStatus");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("operatorType", actor.kind().name());
        root.put("operatorId", actor.operatorId());
        root.put("action", action.name());
        root.put("resourceType", action.resource.name());
        root.put("resourceId", Long.toString(resourceId));
        root.put("outcome", outcome.name());
        root.put("reason", reason.name());
        root.put("occurredAt", now.toString());
        root.put("traceId", traceId.toString());
        root.set("facts", allowed);
        return new Summary(actor.operatorId(), action.name(), action.resource.name(), now, traceId, root.toString());
    }

    private static void copyCount(Map<String, ?> facts, ObjectNode target, String key, long max) {
        Object raw = facts.get(key);
        if (raw == null) return;
        // Do not invoke arbitrary Number conversions or toString on untrusted objects.
        long value;
        if (raw instanceof Long number) value = number;
        else if (raw instanceof Integer number) value = number.longValue();
        else throw invalid();
        if (value < 0 || value > max) throw invalid();
        if (key.equals("affectedCount")) target.put(key, value);
        else target.put(key, Long.toString(value));
    }

    private static void copyState(Map<String, ?> facts, ObjectNode target, String key) {
        Object raw = facts.get(key);
        if (raw == null) return;
        String value;
        if (raw instanceof String text) value = text;
        else if (raw instanceof Enum<?> code) value = code.name();
        else throw invalid();
        if (!STATES.contains(value)) throw invalid();
        target.put(key, value);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid safe audit facts");
    }

    public enum Resource { USER, ROLE, APPLICATION, OUTBOX }
    public enum Outcome { SUCCESS, DENIED, CONFLICT, FAILURE }
    public enum Reason {
        NONE(Outcome.SUCCESS), UNAUTHENTICATED(Outcome.DENIED), FORBIDDEN(Outcome.DENIED),
        SELF_APPROVAL(Outcome.DENIED), CROSS_DEPARTMENT(Outcome.DENIED),
        VERSION_CONFLICT(Outcome.CONFLICT), EXPIRED(Outcome.CONFLICT), PAYLOAD_CONFLICT(Outcome.CONFLICT),
        INVALID_INPUT(Outcome.FAILURE), DEPENDENCY_UNAVAILABLE(Outcome.FAILURE), INTERNAL_FAILURE(Outcome.FAILURE);
        private final Outcome outcome;
        Reason(Outcome outcome) { this.outcome = outcome; }
    }
    public enum Action {
        USER_CREATED(Resource.USER), USER_PROFILE_CHANGED(Resource.USER), USER_STATUS_CHANGED(Resource.USER),
        PASSWORD_CHANGED(Resource.USER), PASSWORD_RESET(Resource.USER), USER_ROLES_REPLACED(Resource.USER),
        ROLE_CREATED(Resource.ROLE), ROLE_UPDATED(Resource.ROLE), ROLE_PERMISSIONS_REPLACED(Resource.ROLE),
        APPLICATION_SUBMITTED(Resource.APPLICATION), APPLICATION_L1_APPROVED(Resource.APPLICATION),
        APPLICATION_L2_APPROVED(Resource.APPLICATION), APPLICATION_REJECTED(Resource.APPLICATION),
        APPLICATION_CANCELLED(Resource.APPLICATION), APPLICATION_EXPIRED(Resource.APPLICATION),
        APPLICATION_CONFIRMED(Resource.APPLICATION), APPLICATION_CONFLICT(Resource.APPLICATION),
        OUTBOX_RETRY_REQUESTED(Resource.OUTBOX);
        private final Resource resource;
        Action(Resource resource) { this.resource = resource; }
    }

    /** Only the factory can construct a summary; no raw object graph is retained. */
    public static final class Summary {
        private final String operatorId;
        private final String action;
        private final String resourceType;
        private final Instant occurredAt;
        private final UUID traceId;
        private final String json;

        private Summary(String operatorId, String action, String resourceType, Instant occurredAt, UUID traceId, String json) {
            this.operatorId = operatorId;
            this.action = action;
            this.resourceType = resourceType;
            this.occurredAt = occurredAt;
            this.traceId = traceId;
            this.json = json;
        }
        public String operatorId() { return operatorId; }
        public String action() { return action; }
        public String resourceType() { return resourceType; }
        public Instant occurredAt() { return occurredAt; }
        public UUID traceId() { return traceId; }
        public String json() { return json; }
        @Override public String toString() { return json; }
    }
}
