package edu.fudan.campus.classroom.history;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import edu.fudan.campus.classroom.audit.OperationActor;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Immutable history facts from an already validated business decision; never an authorization API. */
public final class ApplicationHistoryRules {
    private static final Set<String> STATES = Set.of("PENDING_L1", "PENDING_L2", "CONFIRMING", "APPROVED",
            "REJECTED", "CANCELLED", "EXPIRED", "CONFLICT", "CANCELLING", "ENDING_EARLY", "ENDED_EARLY");
    private final Clock clock;

    public ApplicationHistoryRules(Clock clock) { this.clock = Objects.requireNonNull(clock, "clock"); }

    public Event submitted(long applicationId, OperationActor actor, UUID traceId) {
        requireContext(applicationId, actor, traceId);
        requireActor(Kind.SUBMITTED, actor);
        return event(applicationId, Kind.SUBMITTED, actor, null, "PENDING_L1", 0, traceId);
    }

    /** Enum.name bridges future private decision types without copying another branch's state enum. */
    public Optional<Event> recordChange(long applicationId, Kind kind, OperationActor actor,
                                        Enum<?> previousState, Enum<?> resultingState,
                                        long previousVersion, long resultingVersion, UUID traceId) {
        requireContext(applicationId, actor, traceId);
        String before = stateCode(previousState);
        String after = stateCode(resultingState);
        if (kind == null || previousVersion < 0 || resultingVersion < 0) throw invalid();
        if (kind == Kind.NOOP) {
            if (!before.equals(after) || previousVersion != resultingVersion) throw invalid();
            return Optional.empty();
        }
        if (kind == Kind.SUBMITTED || previousVersion == Long.MAX_VALUE
                || resultingVersion != previousVersion + 1 || before.equals(after) || !after.equals(kind.target)) {
            throw invalid();
        }
        requireActor(kind, actor);
        return Optional.of(event(applicationId, kind, actor, before, after, resultingVersion, traceId));
    }

    /** Full-history invariant check, not a validator for a partial page or for business permissions. */
    public List<Event> completeTimeline(long applicationId, Collection<Event> supplied) {
        if (applicationId <= 0 || supplied == null || supplied.isEmpty()) throw invalid();
        var events = new ArrayList<>(supplied);
        for (Event event : events) {
            if (event == null || event.applicationId != applicationId) throw invalid();
        }
        events.sort(Comparator.comparingLong(Event::version));
        Event first = events.get(0);
        if (first.version != 0 || first.kind != Kind.SUBMITTED || first.fromStatus != null) throw invalid();
        for (int i = 1; i < events.size(); i++) {
            Event previous = events.get(i - 1);
            Event current = events.get(i);
            if (previous.version == Long.MAX_VALUE || current.version != previous.version + 1
                    || !Objects.equals(current.fromStatus, previous.toStatus)) throw invalid();
        }
        return List.copyOf(events);
    }

    private Event event(long id, Kind kind, OperationActor actor, String before, String after, long version, UUID trace) {
        return new Event(id, kind, actor, before, after, version, clock.instant().truncatedTo(ChronoUnit.MICROS), trace);
    }

    private static void requireContext(long id, OperationActor actor, UUID trace) {
        if (id <= 0 || actor == null || actor.kind() == OperationActor.Kind.ANONYMOUS || trace == null) throw invalid();
    }

    private static String stateCode(Enum<?> value) {
        if (value == null || !STATES.contains(value.name())) throw invalid();
        return value.name();
    }

    private static void requireActor(Kind kind, OperationActor actor) {
        OperationActor.Kind required = kind.system ? OperationActor.Kind.SYSTEM : OperationActor.Kind.USER;
        if (actor.kind() != required) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid application history facts");
    }

    public enum Kind {
        SUBMITTED("PENDING_L1", false), LEVEL_ONE_APPROVED("PENDING_L2", false),
        LEVEL_TWO_APPROVED("CONFIRMING", false), REJECTED("REJECTED", false), CANCELLED("CANCELLED", false),
        CANCELLING("CANCELLING", false), ENDING_EARLY("ENDING_EARLY", false),
        RESERVATION_CANCELLED("CANCELLED", true), ENDED_EARLY("ENDED_EARLY", true),
        EXPIRED("EXPIRED", true), CONFIRMED("APPROVED", true), CONFLICT("CONFLICT", true), NOOP(null, false);
        private final String target;
        private final boolean system;
        Kind(String target, boolean system) { this.target = target; this.system = system; }
    }

    /** Factory-only, immutable, bounded metadata. No purpose, approval comment or arbitrary detail. */
    public static final class Event {
        private final long applicationId;
        private final Kind kind;
        private final OperationActor actor;
        private final String fromStatus;
        private final String toStatus;
        private final long version;
        private final Instant occurredAt;
        private final UUID traceId;

        private Event(long applicationId, Kind kind, OperationActor actor, String fromStatus, String toStatus,
                       long version, Instant occurredAt, UUID traceId) {
            this.applicationId = applicationId;
            this.kind = kind;
            this.actor = actor;
            this.fromStatus = fromStatus;
            this.toStatus = toStatus;
            this.version = version;
            this.occurredAt = occurredAt;
            this.traceId = traceId;
        }
        public long applicationId() { return applicationId; }
        public Kind kind() { return kind; }
        public OperationActor actor() { return actor; }
        public String fromStatus() { return fromStatus; }
        public String toStatus() { return toStatus; }
        public long version() { return version; }
        public Instant occurredAt() { return occurredAt; }
        public UUID traceId() { return traceId; }
        public String eventKey() { return "application:" + applicationId + ":v" + version; }

        public String json() {
            var root = JsonNodeFactory.instance.objectNode();
            root.put("applicationId", Long.toString(applicationId));
            root.put("eventKey", eventKey());
            root.put("eventType", kind.name());
            root.put("operatorType", actor.kind().name());
            root.put("operatorId", actor.operatorId());
            if (fromStatus == null) root.putNull("fromStatus");
            else root.put("fromStatus", fromStatus);
            root.put("toStatus", toStatus);
            root.put("version", Long.toString(version));
            root.put("occurredAt", occurredAt.toString());
            root.put("traceId", traceId.toString());
            return root.toString();
        }

        @Override public String toString() {
            return "ApplicationHistoryEvent[applicationId=" + applicationId + ",version=" + version + ",kind=" + kind + "]";
        }
    }
}
