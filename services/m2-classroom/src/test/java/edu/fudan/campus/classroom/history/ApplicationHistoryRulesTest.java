package edu.fudan.campus.classroom.history;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.classroom.audit.OperationActor;
import edu.fudan.campus.classroom.history.ApplicationHistoryRules.Event;
import edu.fudan.campus.classroom.history.ApplicationHistoryRules.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApplicationHistoryRulesTest {
    private static final Instant NOW = Instant.parse("2026-11-02T13:30:00.123456789Z");
    private static final UUID TRACE = UUID.fromString("30beff2c-25d3-4d05-a2ce-680433eeb786");
    private final ApplicationHistoryRules rules = new ApplicationHistoryRules(Clock.fixed(NOW, ZoneId.of("Asia/Shanghai")));
    private final ObjectMapper json = new ObjectMapper();

    /** Same names as the private plan; production rules accept real decision enums directly later. */
    enum State {
        PENDING_L1, PENDING_L2, CONFIRMING, APPROVED, REJECTED, CANCELLED, EXPIRED, CONFLICT;
        @Override public String toString() { return "unsafe-enum-value"; }
    }
    enum UnknownState { SENTINEL_SECRET }

    @Test
    void submissionCapturesTrustedActorInitialVersionAndServerTime() throws Exception {
        Event event = rules.submitted(19, OperationActor.user(17), TRACE);
        assertThat(event.applicationId()).isEqualTo(19);
        assertThat(event.kind()).isEqualTo(Kind.SUBMITTED);
        assertThat(event.version()).isZero();
        assertThat(event.fromStatus()).isNull();
        assertThat(event.toStatus()).isEqualTo("PENDING_L1");
        assertThat(event.actor().operatorId()).isEqualTo("17");
        assertThat(event.occurredAt()).isEqualTo(Instant.parse("2026-11-02T13:30:00.123456Z"));
        assertThat(event.traceId()).isEqualTo(TRACE);
        var parsed = json.readTree(event.json());
        assertThat(parsed.get("fromStatus").isNull()).isTrue();
        assertThat(parsed.get("applicationId").isTextual()).isTrue();
        assertThat(parsed.get("eventKey").asText()).isEqualTo("application:19:v0");
    }

    @ParameterizedTest
    @MethodSource("recordedChanges")
    void recordsCoherentDecisionFactsWithoutEnumToString(Kind kind, State from, State to, OperationActor actor) throws Exception {
        Event event = rules.recordChange(19, kind, actor, from, to, 3, 4, TRACE).orElseThrow();
        var parsed = json.readTree(event.json());
        assertThat(parsed.get("eventType").asText()).isEqualTo(kind.name());
        assertThat(parsed.get("fromStatus").asText()).isEqualTo(from.name());
        assertThat(parsed.get("toStatus").asText()).isEqualTo(to.name());
        assertThat(parsed.get("version").asText()).isEqualTo("4");
        assertThat(parsed.get("operatorType").asText()).isEqualTo(actor.kind().name());
        assertThat(parsed.get("operatorId").asText()).isEqualTo(actor.operatorId());
        assertThat(event.json()).doesNotContain("unsafe-enum-value", "comment", "purpose", "password", "token");
    }

    static Stream<Arguments> recordedChanges() {
        var user = OperationActor.user(17);
        var system = OperationActor.system();
        return Stream.of(Arguments.of(Kind.LEVEL_ONE_APPROVED, State.PENDING_L1, State.PENDING_L2, user),
                Arguments.of(Kind.LEVEL_TWO_APPROVED, State.PENDING_L2, State.CONFIRMING, user),
                Arguments.of(Kind.REJECTED, State.PENDING_L1, State.REJECTED, user),
                Arguments.of(Kind.CANCELLED, State.PENDING_L2, State.CANCELLED, user),
                Arguments.of(Kind.EXPIRED, State.CONFIRMING, State.EXPIRED, system),
                Arguments.of(Kind.CONFIRMED, State.CONFIRMING, State.APPROVED, system),
                Arguments.of(Kind.CONFLICT, State.CONFIRMING, State.CONFLICT, system));
    }

    @Test
    void noOpProducesNoHistoryAndDoesNotEvenReadTheClock() {
        Clock unreadable = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { throw new AssertionError("NOOP must not create a timestamped event"); }
        };
        var noOp = new ApplicationHistoryRules(unreadable);
        assertThat(noOp.recordChange(19, Kind.NOOP, OperationActor.user(17), State.CANCELLED, State.CANCELLED, 7, 7, TRACE))
                .isEmpty();
        assertThat(noOp.recordChange(19, Kind.NOOP, OperationActor.system(), State.APPROVED, State.APPROVED, 7, 7, TRACE))
                .isEmpty();
    }

    @Test
    void inconsistentNoOpCannotHideAVersionOrStateChange() {
        assertThatThrownBy(() -> rules.recordChange(19, Kind.NOOP, OperationActor.user(17), State.PENDING_L1, State.PENDING_L2, 0, 0, TRACE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.recordChange(19, Kind.NOOP, OperationActor.user(17), State.PENDING_L1, State.PENDING_L1, 0, 1, TRACE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @MethodSource("invalidVersions")
    void changesRequireExactlyOneVersionAdvanceWithoutOverflow(long previous, long resulting) {
        assertThatThrownBy(() -> rules.recordChange(19, Kind.LEVEL_ONE_APPROVED, OperationActor.user(17),
                State.PENDING_L1, State.PENDING_L2, previous, resulting, TRACE)).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Arguments> invalidVersions() {
        return Stream.of(Arguments.of(-1L, 0L), Arguments.of(0L, -1L), Arguments.of(0L, 2L),
                Arguments.of(2L, 2L), Arguments.of(Long.MAX_VALUE, 0L), Arguments.of(Long.MAX_VALUE, Long.MAX_VALUE));
    }

    @Test
    void kindTargetAndActualChangeMustAgree() {
        assertThatThrownBy(() -> rules.recordChange(19, Kind.LEVEL_ONE_APPROVED, OperationActor.user(17),
                State.PENDING_L1, State.CONFIRMING, 0, 1, TRACE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.recordChange(19, Kind.LEVEL_ONE_APPROVED, OperationActor.user(17),
                State.PENDING_L2, State.PENDING_L2, 0, 1, TRACE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.recordChange(19, Kind.SUBMITTED, OperationActor.user(17),
                State.PENDING_L1, State.PENDING_L2, 0, 1, TRACE)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @MethodSource("wrongActors")
    void backgroundFactsAndHumanDecisionsCannotSwapActorKinds(Kind kind, State target, OperationActor actor) {
        assertThatThrownBy(() -> rules.recordChange(19, kind, actor, State.CONFIRMING, target, 0, 1, TRACE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Arguments> wrongActors() {
        return Stream.of(Arguments.of(Kind.EXPIRED, State.EXPIRED, OperationActor.user(17)),
                Arguments.of(Kind.CONFIRMED, State.APPROVED, OperationActor.user(17)),
                Arguments.of(Kind.CONFLICT, State.CONFLICT, OperationActor.user(17)),
                Arguments.of(Kind.CANCELLED, State.CANCELLED, OperationActor.system()),
                Arguments.of(Kind.REJECTED, State.REJECTED, OperationActor.system()),
                Arguments.of(Kind.CANCELLED, State.CANCELLED, OperationActor.anonymous()));
    }

    @Test
    void malformedContextAndUnknownStateFailWithoutInputOrCause() {
        assertThatThrownBy(() -> rules.submitted(0, OperationActor.user(17), TRACE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.submitted(19, OperationActor.system(), TRACE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.submitted(19, OperationActor.anonymous(), TRACE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.submitted(19, null, TRACE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.submitted(19, OperationActor.user(17), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.recordChange(19, Kind.LEVEL_ONE_APPROVED, OperationActor.user(17),
                UnknownState.SENTINEL_SECRET, State.PENDING_L2, 0, 1, TRACE))
                .isInstanceOfSatisfying(IllegalArgumentException.class, error -> {
                    assertThat(error.getMessage()).isEqualTo("Invalid application history facts");
                    assertThat(error.getCause()).isNull();
                });
        assertThatThrownBy(() -> rules.recordChange(19, Kind.LEVEL_ONE_APPROVED, OperationActor.user(17),
                null, State.PENDING_L2, 0, 1, TRACE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fullTimelineUsesVersionsEvenWhenWallClockMovesBackwards() {
        Event submitted = rules.submitted(19, OperationActor.user(17), TRACE);
        var earlierClock = new ApplicationHistoryRules(Clock.fixed(NOW.minusSeconds(60), ZoneOffset.UTC));
        Event approved = change(earlierClock, Kind.LEVEL_ONE_APPROVED, State.PENDING_L1, State.PENDING_L2, 0, 1);
        var input = new ArrayList<>(List.of(approved, submitted));
        var timeline = rules.completeTimeline(19, input);
        assertThat(timeline).extracting(Event::version).containsExactly(0L, 1L);
        assertThat(timeline.get(1).occurredAt()).isBefore(timeline.get(0).occurredAt());
        assertThat(input).containsExactly(approved, submitted);
        input.clear();
        assertThat(timeline).hasSize(2);
        assertThatThrownBy(() -> timeline.add(submitted)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void duplicateVersionIsRejectedEvenWhenEventPayloadsDiffer() {
        Event submitted = rules.submitted(19, OperationActor.user(17), TRACE);
        Event first = change(rules, Kind.LEVEL_ONE_APPROVED, State.PENDING_L1, State.PENDING_L2, 0, 1);
        Event alternative = change(rules, Kind.REJECTED, State.PENDING_L1, State.REJECTED, 0, 1);
        assertThat(first.eventKey()).isEqualTo(alternative.eventKey());
        assertThatThrownBy(() -> rules.completeTimeline(19, List.of(submitted, first, alternative)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void incompleteMixedOrBrokenTimelinesAreRejected() {
        Event submitted = rules.submitted(19, OperationActor.user(17), TRACE);
        Event first = change(rules, Kind.LEVEL_ONE_APPROVED, State.PENDING_L1, State.PENDING_L2, 0, 1);
        Event gap = change(rules, Kind.LEVEL_TWO_APPROVED, State.PENDING_L2, State.CONFIRMING, 1, 2);
        Event badLink = change(rules, Kind.REJECTED, State.PENDING_L1, State.REJECTED, 1, 2);
        assertThatThrownBy(() -> rules.completeTimeline(19, List.of(first))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.completeTimeline(19, List.of(submitted, gap))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.completeTimeline(19, List.of(submitted, first, badLink))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.completeTimeline(19, List.of(submitted, rules.submitted(20, OperationActor.user(17), TRACE))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.completeTimeline(19, Arrays.asList(submitted, null))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.completeTimeline(19, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> rules.completeTimeline(19, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void eventKeyDependsOnlyOnApplicationAndVersionNotTimeOrTrace() throws Exception {
        var later = new ApplicationHistoryRules(Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC));
        Event first = rules.submitted(Long.MAX_VALUE, OperationActor.user(Long.MAX_VALUE), TRACE);
        Event repeated = later.submitted(Long.MAX_VALUE, OperationActor.user(Long.MAX_VALUE), UUID.randomUUID());
        assertThat(first.eventKey()).isEqualTo(repeated.eventKey());
        assertThat(first.json()).isNotEqualTo(repeated.json());
        assertThat(first.eventKey()).isNotEqualTo(rules.submitted(19, OperationActor.user(17), TRACE).eventKey());
        Event versionMax = rules.recordChange(Long.MAX_VALUE, Kind.REJECTED, OperationActor.user(17),
                State.PENDING_L1, State.REJECTED, Long.MAX_VALUE - 1, Long.MAX_VALUE, TRACE).orElseThrow();
        assertThat(versionMax.eventKey()).hasSizeLessThanOrEqualTo(64);
        assertThat(json.readTree(versionMax.json()).get("version").asText()).isEqualTo(Long.toString(Long.MAX_VALUE));
    }

    private Event change(ApplicationHistoryRules source, Kind kind, State from, State to, long oldVersion, long newVersion) {
        return source.recordChange(19, kind, OperationActor.user(17), from, to, oldVersion, newVersion, TRACE).orElseThrow();
    }
}
