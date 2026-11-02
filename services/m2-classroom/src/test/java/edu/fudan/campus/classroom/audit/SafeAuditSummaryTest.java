package edu.fudan.campus.classroom.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static edu.fudan.campus.classroom.audit.SafeAuditSummary.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SafeAuditSummaryTest {
    private static final Instant NOW = Instant.parse("2026-11-02T13:00:00.123456789Z");
    private static final UUID TRACE = UUID.fromString("b8045e61-cdb2-4f69-a93c-0d2613c588a9");
    private final SafeAuditSummary summaries = new SafeAuditSummary(Clock.fixed(NOW, ZoneId.of("Asia/Shanghai")));
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void credentialsAndUnknownGraphsNeverEnterSummary() throws Exception {
        var facts = new HashMap<String, Object>();
        facts.put("password", "sentinel-password");
        facts.put("passwordHash", "sentinel-hash");
        facts.put("token", "sentinel-jwt");
        facts.put("Authorization", "Bearer sentinel-service-secret");
        facts.put("email", "sentinel@example.edu");
        facts.put("purpose", "sentinel-private-purpose");
        facts.put("comment", "sentinel-private-comment");
        facts.put("request", new NeverInspect());
        facts.put("exception", new NeverInspect());
        facts.put("operatorId", "spoofed-operator");
        facts.put("action", "spoofed-action");
        facts.put("resourceType", "spoofed-resource");
        facts.put("affectedCount", 3);
        facts.put("toStatus", "ACTIVE");
        var summary = create(Action.USER_PROFILE_CHANGED, facts);
        var parsed = json.readTree(summary.json());
        assertThat(parsed.get("operatorId").asText()).isEqualTo("17");
        assertThat(parsed.get("action").asText()).isEqualTo("USER_PROFILE_CHANGED");
        assertThat(parsed.get("resourceType").asText()).isEqualTo("USER");
        assertThat(parsed.get("facts").size()).isEqualTo(2);
        assertThat(parsed.at("/facts/affectedCount").asInt()).isEqualTo(3);
        assertThat(parsed.at("/facts/toStatus").asText()).isEqualTo("ACTIVE");
        assertThat(summary.json()).doesNotContain("sentinel", "spoofed", "password", "Authorization", "request", "exception");
        assertThat(summary.toString()).isEqualTo(summary.json());
    }

    static final class NeverInspect {
        public String getPassword() { throw new AssertionError("Unknown graph must not be serialized"); }
        @Override public String toString() { throw new AssertionError("Unknown graph must not be inspected"); }
    }

    @Test
    void mutableInputIsSnapshottedAndUnknownChangesCannotAppearLater() throws Exception {
        var input = new HashMap<String, Object>();
        input.put("affectedCount", 2);
        input.put("fromStatus", "ACTIVE");
        var summary = create(Action.ROLE_UPDATED, input);
        String before = summary.json();
        input.put("affectedCount", 900);
        input.put("fromStatus", "DISABLED");
        input.put("password", "later-sensitive-value");
        assertThat(summary.json()).isEqualTo(before);
        assertThat(json.readTree(before).at("/facts/affectedCount").asInt()).isEqualTo(2);
        assertThat(summary.resourceType()).isEqualTo("ROLE");
    }

    @Test
    void largeIdsVersionsAndServerTimeRemainExact() throws Exception {
        var summary = summaries.create(OperationActor.user(Long.MAX_VALUE), Action.APPLICATION_L1_APPROVED,
                Long.MAX_VALUE, Outcome.SUCCESS, Reason.NONE, TRACE,
                Map.of("previousVersion", Long.MAX_VALUE - 1, "currentVersion", Long.MAX_VALUE));
        var parsed = json.readTree(summary.json());
        assertThat(parsed.get("operatorId").isTextual()).isTrue();
        assertThat(parsed.get("resourceId").asText()).isEqualTo(Long.toString(Long.MAX_VALUE));
        assertThat(parsed.at("/facts/currentVersion").isTextual()).isTrue();
        assertThat(parsed.at("/facts/currentVersion").asText()).isEqualTo(Long.toString(Long.MAX_VALUE));
        assertThat(summary.occurredAt()).isEqualTo(Instant.parse("2026-11-02T13:00:00.123456Z"));
        assertThat(parsed.get("occurredAt").asText()).isEqualTo(summary.occurredAt().toString());
        assertThat(summary.traceId()).isEqualTo(TRACE);
        assertThat(parsed.get("traceId").asText()).isEqualTo(TRACE.toString());
        assertThat(summary.resourceType()).isEqualTo("APPLICATION");
    }

    @Test
    void enumNameIsUsedWithoutCallingPotentiallyUnsafeToString() throws Exception {
        var summary = create(Action.USER_STATUS_CHANGED, Map.of("fromStatus", TestStatus.ACTIVE, "toStatus", TestStatus.DISABLED));
        assertThat(json.readTree(summary.json()).at("/facts/toStatus").asText()).isEqualTo("DISABLED");
        assertThat(summary.json()).doesNotContain("unsafe-enum-value");
    }

    enum TestStatus {
        ACTIVE, DISABLED;
        @Override public String toString() { return "unsafe-enum-value"; }
    }

    @Test
    void systemAndAnonymousAreDistinctAndAnonymousCannotClaimSuccess() throws Exception {
        var system = summaries.create(OperationActor.system(), Action.APPLICATION_EXPIRED, 3,
                Outcome.SUCCESS, Reason.NONE, TRACE, null);
        assertThat(system.operatorId()).isEqualTo("SYSTEM");
        assertThat(json.readTree(system.json()).get("operatorType").asText()).isEqualTo("SYSTEM");
        var denied = summaries.create(OperationActor.anonymous(), Action.USER_PROFILE_CHANGED, 3,
                Outcome.DENIED, Reason.UNAUTHENTICATED, TRACE, Map.of());
        assertThat(denied.operatorId()).isEqualTo("ANONYMOUS");
        assertThat(json.readTree(denied.json()).get("reason").asText()).isEqualTo("UNAUTHENTICATED");
        assertThatThrownBy(() -> summaries.create(OperationActor.anonymous(), Action.USER_CREATED, 3,
                Outcome.SUCCESS, Reason.NONE, TRACE, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> summaries.create(OperationActor.anonymous(), Action.USER_CREATED, 3,
                Outcome.DENIED, Reason.FORBIDDEN, TRACE, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingMetadataAndNullOptionalValuesAreEmptyWithoutInventedFacts() throws Exception {
        assertThat(json.readTree(create(Action.ROLE_CREATED, null).json()).get("facts").isEmpty()).isTrue();
        var facts = new HashMap<String, Object>();
        facts.put("toStatus", null);
        facts.put("affectedCount", 0);
        assertThat(json.readTree(create(Action.ROLE_CREATED, facts).json()).at("/facts/affectedCount").asInt()).isZero();
        assertThat(json.readTree(create(Action.OUTBOX_RETRY_REQUESTED, facts).json()).get("resourceType").asText()).isEqualTo("OUTBOX");
    }

    @ParameterizedTest
    @MethodSource("invalidMetadata")
    void invalidAllowedValuesFailWithoutEchoingInputOrTraversingObjects(String key, Object value) {
        assertThatThrownBy(() -> create(Action.USER_STATUS_CHANGED, Map.of(key, value)))
                .isInstanceOfSatisfying(IllegalArgumentException.class, error -> {
                    assertThat(error.getMessage()).isEqualTo("Invalid safe audit facts");
                    assertThat(error.getCause()).isNull();
                });
    }

    static Stream<Arguments> invalidMetadata() {
        return Stream.of(Arguments.of("affectedCount", -1), Arguments.of("affectedCount", 1001),
                Arguments.of("affectedCount", 1.2), Arguments.of("affectedCount", BigInteger.ONE),
                Arguments.of("currentVersion", "sentinel-token"), Arguments.of("previousVersion", -1L),
                Arguments.of("fromStatus", "Bearer sentinel-token"), Arguments.of("toStatus", "ACTIVE\nsecret"),
                Arguments.of("toStatus", new NeverInspect()), Arguments.of("affectedCount", new NeverInspect()));
    }

    @ParameterizedTest
    @MethodSource("mismatchedReasons")
    void outcomeCannotContradictItsFiniteReason(Outcome outcome, Reason reason) {
        assertThatThrownBy(() -> summaries.create(OperationActor.user(17), Action.USER_CREATED, 3,
                outcome, reason, TRACE, null)).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Arguments> mismatchedReasons() {
        return Stream.of(Arguments.of(Outcome.SUCCESS, Reason.INTERNAL_FAILURE), Arguments.of(Outcome.DENIED, Reason.NONE),
                Arguments.of(Outcome.FAILURE, Reason.FORBIDDEN), Arguments.of(Outcome.CONFLICT, Reason.INVALID_INPUT));
    }

    @Test
    void malformedContextAndActorShapesAreRejected() {
        assertThatThrownBy(() -> OperationActor.user(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OperationActor(OperationActor.Kind.SYSTEM, 1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OperationActor(OperationActor.Kind.ANONYMOUS, 1L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OperationActor(null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> summaries.create(null, Action.USER_CREATED, 3, Outcome.SUCCESS, Reason.NONE, TRACE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> summaries.create(OperationActor.user(17), null, 3, Outcome.SUCCESS, Reason.NONE, TRACE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> summaries.create(OperationActor.user(17), Action.USER_CREATED, 0, Outcome.SUCCESS, Reason.NONE, TRACE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> summaries.create(OperationActor.user(17), Action.USER_CREATED, 3, Outcome.SUCCESS, Reason.NONE, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void clockZoneDoesNotChangeTheRecordedInstant() {
        var utc = new SafeAuditSummary(Clock.fixed(NOW, ZoneOffset.UTC));
        assertThat(utc.create(OperationActor.user(17), Action.USER_CREATED, 3, Outcome.SUCCESS, Reason.NONE, TRACE, null).json())
                .isEqualTo(create(Action.USER_CREATED, null).json());
    }

    private Summary create(Action action, Map<String, ?> facts) {
        return summaries.create(OperationActor.user(17), action, 3, Outcome.SUCCESS, Reason.NONE, TRACE, facts);
    }
}
