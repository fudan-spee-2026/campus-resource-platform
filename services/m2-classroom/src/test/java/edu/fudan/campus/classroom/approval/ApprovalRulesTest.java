package edu.fudan.campus.classroom.approval;

import edu.fudan.campus.classroom.approval.ApprovalRules.Action;
import edu.fudan.campus.classroom.approval.ApprovalRules.Actor;
import edu.fudan.campus.classroom.approval.ApprovalRules.Decision;
import edu.fudan.campus.classroom.approval.ApprovalRules.Effect;
import edu.fudan.campus.classroom.approval.ApprovalRules.Snapshot;
import edu.fudan.campus.classroom.approval.ApprovalRules.Status;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApprovalRulesTest {
    private static final Instant NOW = Instant.parse("2026-11-02T08:00:00Z");
    private static final Instant DEADLINE = NOW.plusSeconds(3600);
    private static final String L1 = "classroom:approve:l1";
    private static final String L2 = "classroom:approve:l2";
    private static final Set<String> ALL = Set.of(L1, L2, "classroom:read:all", "user:manage", "role:manage");
    private final ApprovalRules rules = at(NOW);

    @Test
    void levelOneAdvancesOnlyToLevelTwoAndDoesNotChangeStoredExpiry() {
        Snapshot application = snapshot(Status.PENDING_L1);
        Decision decision = rules.approve(application, actor(2, "SPEE", L1), 4);
        assertThat(decision.from()).isEqualTo(Status.PENDING_L1);
        assertThat(decision.to()).isEqualTo(Status.PENDING_L2);
        assertThat(decision.action()).isEqualTo(Action.APPROVE);
        assertThat(decision.effect()).isEqualTo(Effect.NONE);
        assertThat(decision.expectedVersion()).isEqualTo(4);
        assertThat(decision.resultingVersion()).isEqualTo(5);
        assertThat(decision.operatorId()).isEqualTo(2L);
        assertThat(decision.occurredAt()).isEqualTo(NOW);
        assertThat(application.status()).isEqualTo(Status.PENDING_L1);
        assertThat(application.expiresAt()).isEqualTo(DEADLINE);
    }

    @Test
    void levelTwoRequiresBlockIntentAndNeverDeclaresReservationApproved() {
        Snapshot application = snapshot(Status.PENDING_L2);
        Decision decision = rules.approve(application, actor(3, null, L2), 4);
        assertThat(decision.to()).isEqualTo(Status.CONFIRMING).isNotEqualTo(Status.APPROVED);
        assertThat(decision.effect()).isEqualTo(Effect.BLOCK_REQUIRED);
        assertThat(decision.changed()).isTrue();
        assertThat(application.expiresAt()).isEqualTo(DEADLINE);
    }

    @Test
    void selfCannotApproveEvenWithAllGrants() {
        Actor applicant = new Actor(1, "SPEE", ALL);
        for (Status status : new Status[]{Status.PENDING_L1, Status.PENDING_L2}) {
            expectFailure(CommonErrorCode.FORBIDDEN, () -> rules.approve(snapshot(status), applicant, 4));
        }
    }

    @Test
    void selfCannotRejectEvenWithAllGrants() {
        Actor applicant = new Actor(1, "SPEE", ALL);
        for (Status status : new Status[]{Status.PENDING_L1, Status.PENDING_L2}) {
            expectFailure(CommonErrorCode.FORBIDDEN, () -> rules.reject(snapshot(status), applicant, 4, "驳回"));
        }
    }

    @Test
    void sameUserCannotHandleBothLevelsEvenWithAllGrants() {
        Actor firstReviewer = new Actor(2, "SPEE", ALL);
        expectFailure(CommonErrorCode.FORBIDDEN,
                () -> rules.approve(snapshot(Status.PENDING_L2), firstReviewer, 4));
        expectFailure(CommonErrorCode.FORBIDDEN,
                () -> rules.reject(snapshot(Status.PENDING_L2), firstReviewer, 4, "驳回"));
    }

    @Test
    void levelOneUsesSnapshotDepartmentAndCurrentReviewerScope() {
        Snapshot application = snapshot(Status.PENDING_L1);
        assertThat(rules.approve(application, actor(2, "SPEE", L1), 4).changed()).isTrue();
        Actor movedReviewer = actor(2, "OTHER", L1);
        expectFailure(CommonErrorCode.NOT_FOUND, () -> rules.approve(application, movedReviewer, 4));
        expectFailure(CommonErrorCode.NOT_FOUND, () -> rules.reject(application, movedReviewer, 4, "驳回"));
        expectFailure(CommonErrorCode.NOT_FOUND, () -> rules.approve(application, actor(2, null, L1), 4));
    }

    static Stream<Arguments> missingReviewPermissions() {
        return Stream.of(
                Arguments.of(Status.PENDING_L1, Set.of()),
                Arguments.of(Status.PENDING_L1, Set.of(L2)),
                Arguments.of(Status.PENDING_L2, Set.of(L1)),
                Arguments.of(Status.PENDING_L1, Set.of("classroom:read:all")),
                Arguments.of(Status.PENDING_L2, Set.of("classroom:read:all")),
                Arguments.of(Status.PENDING_L1, Set.of("user:manage", "role:manage")));
    }

    @ParameterizedTest
    @MethodSource("missingReviewPermissions")
    void managementOrOtherLevelPermissionsDoNotGrantReview(Status status, Set<String> permissions) {
        Actor actor = new Actor(3, "SPEE", permissions);
        expectFailure(CommonErrorCode.FORBIDDEN, () -> rules.approve(snapshot(status), actor, 4));
        expectFailure(CommonErrorCode.FORBIDDEN, () -> rules.reject(snapshot(status), actor, 4, "驳回"));
    }

    @Test
    void actorGrantsAreDefensivelyCopiedAndNewGrantsRequireFreshTrustedContext() {
        Set<String> permissions = new HashSet<>();
        Actor prior = new Actor(3, "SPEE", permissions);
        permissions.add(L1);
        expectFailure(CommonErrorCode.FORBIDDEN, () -> rules.approve(snapshot(Status.PENDING_L1), prior, 4));
        Actor current = new Actor(3, "SPEE", permissions);
        assertThat(rules.approve(snapshot(Status.PENDING_L1), current, 4).changed()).isTrue();
        assertThatThrownBy(() -> current.permissions().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"PENDING_L1", "PENDING_L2"})
    void reviewAndCancellationRejectAtOrAfterDeadlineWithoutScanner(Status status) {
        Actor reviewer = new Actor(3, "SPEE", ALL);
        Actor owner = actor(1, null);
        for (Instant now : new Instant[]{DEADLINE, DEADLINE.plusNanos(1)}) {
            ApprovalRules expiredRules = at(now);
            expectFailure(CommonErrorCode.CONFLICT, () -> expiredRules.approve(snapshot(status), reviewer, 4));
            expectFailure(CommonErrorCode.CONFLICT, () -> expiredRules.reject(snapshot(status), reviewer, 4, "驳回"));
            expectFailure(CommonErrorCode.CONFLICT, () -> expiredRules.cancel(snapshot(status), owner, 4));
        }
        assertThat(at(DEADLINE.minusNanos(1)).approve(snapshot(status), reviewer, 4).changed()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"CONFIRMING", "APPROVED", "REJECTED", "CANCELLED", "EXPIRED", "CONFLICT"})
    void nonPendingStatesCannotBeReviewed(Status status) {
        Actor reviewer = new Actor(3, "SPEE", ALL);
        expectFailure(CommonErrorCode.CONFLICT, () -> rules.approve(snapshot(status), reviewer, 4));
        expectFailure(CommonErrorCode.CONFLICT, () -> rules.reject(snapshot(status), reviewer, 4, "驳回"));
    }

    @Test
    void staleOrNegativeVersionCannotActOnNextLevel() {
        Snapshot nextLevel = snapshot(Status.PENDING_L2);
        Actor reviewer = new Actor(3, "SPEE", ALL);
        for (long stale : new long[]{3, 5}) {
            expectFailure(CommonErrorCode.CONFLICT, () -> rules.approve(nextLevel, reviewer, stale));
            expectFailure(CommonErrorCode.CONFLICT, () -> rules.reject(nextLevel, reviewer, stale, "驳回"));
            expectFailure(CommonErrorCode.CONFLICT, () -> rules.cancel(nextLevel, actor(1, null), stale));
        }
        expectFailure(CommonErrorCode.BAD_REQUEST, () -> rules.approve(nextLevel, reviewer, -1));
        expectFailure(CommonErrorCode.BAD_REQUEST, () -> rules.reject(nextLevel, reviewer, -1, "驳回"));
        expectFailure(CommonErrorCode.BAD_REQUEST, () -> rules.cancel(nextLevel, actor(1, null), -1));
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"PENDING_L1", "PENDING_L2"})
    void rejectionRequiresNoRemoteOccupancyAndPreservesNormalizedOpinion(Status status) {
        Decision decision = rules.reject(snapshot(status), new Actor(3, "SPEE", ALL), 4, "\u2003理由\n");
        assertThat(decision.to()).isEqualTo(Status.REJECTED);
        assertThat(decision.action()).isEqualTo(Action.REJECT);
        assertThat(decision.comment()).isEqualTo("理由");
        assertThat(decision.effect()).isEqualTo(Effect.NONE);
        assertThat(decision.operatorId()).isEqualTo(3L);
    }

    static Stream<String> invalidComments() {
        return Stream.of(null, "", " \t\n\u2003", "\u00A0\u2007\u202F", "字".repeat(501), "😀".repeat(501), "\uD800");
    }

    @ParameterizedTest
    @MethodSource("invalidComments")
    void rejectionRejectsMissingOversizedOrInvalidUnicodeOpinion(String comment) {
        expectFailure(CommonErrorCode.BAD_REQUEST,
                () -> rules.reject(snapshot(Status.PENDING_L1), actor(2, "SPEE", L1), 4, comment));
    }

    @Test
    void rejectionAcceptsFiveHundredUnicodeCharacters() {
        String comment = "😀".repeat(500);
        assertThat(rules.reject(snapshot(Status.PENDING_L1), actor(2, "SPEE", L1), 4, " " + comment + " ")
                .comment()).isEqualTo(comment);
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"PENDING_L1", "PENDING_L2"})
    void ownerCanCancelPendingApplicationEvenWithoutCurrentApplyPermission(Status status) {
        Decision decision = rules.cancel(snapshot(status), actor(1, null), 4);
        assertThat(decision.to()).isEqualTo(Status.CANCELLED);
        assertThat(decision.action()).isEqualTo(Action.CANCEL);
        assertThat(decision.resultingVersion()).isEqualTo(5);
        assertThat(decision.effect()).isEqualTo(Effect.NONE);
    }

    @ParameterizedTest
    @EnumSource(Status.class)
    void anotherUserCannotCancelEvenWithAllGrantsOrRetryCancelled(Status status) {
        expectFailure(CommonErrorCode.NOT_FOUND,
                () -> rules.cancel(snapshot(status), new Actor(3, "SPEE", ALL), 4));
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"CONFIRMING", "REJECTED", "EXPIRED", "CONFLICT"})
    void ownerCannotCancelNonPendingStates(Status status) {
        expectFailure(CommonErrorCode.CONFLICT, () -> rules.cancel(snapshot(status), actor(1, null), 4));
    }

    @Test
    void ownerRetryOfCancellationIsNoopEvenWithOldVersionAndAfterDeadline() {
        Decision decision = at(DEADLINE.plusSeconds(1)).cancel(snapshot(Status.CANCELLED), actor(1, null), 3);
        assertNoop(decision, Status.CANCELLED);
        assertThat(decision.operatorId()).isEqualTo(1L);
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"PENDING_L1", "PENDING_L2", "CONFIRMING"})
    void expiryAtDeadlineNeedsReleaseOnlyForConfirmingAndIsSystemOperation(Status status) {
        Snapshot application = snapshot(status);
        Decision decision = at(DEADLINE).expire(application);
        assertThat(decision.to()).isEqualTo(Status.EXPIRED);
        assertThat(decision.action()).isEqualTo(Action.EXPIRE);
        assertThat(decision.operatorId()).isNull();
        assertThat(decision.occurredAt()).isEqualTo(DEADLINE);
        assertThat(decision.resultingVersion()).isEqualTo(5);
        assertThat(decision.effect()).isEqualTo(status == Status.CONFIRMING ? Effect.RELEASE_REQUIRED : Effect.NONE);
        assertThat(application.status()).isEqualTo(status);
        assertThat(application.expiresAt()).isEqualTo(DEADLINE);
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"PENDING_L1", "PENDING_L2", "CONFIRMING"})
    void expiryBeforeDeadlineDoesNotChangeVersionOrRequireEffects(Status status) {
        assertNoop(at(DEADLINE.minusNanos(1)).expire(snapshot(status)), status);
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"APPROVED", "REJECTED", "CANCELLED", "EXPIRED", "CONFLICT"})
    void scannerDoesNotRevokeSuccessfulBookingOrReviveTerminalStates(Status status) {
        assertNoop(at(DEADLINE.plusSeconds(86400)).expire(snapshot(status)), status);
    }

    @Test
    void levelTwoSnapshotCannotInventMissingLevelOneHistory() {
        assertThatThrownBy(() -> new Snapshot(10, 1, "SPEE", Status.PENDING_L2, 4, DEADLINE, null, DEADLINE, DEADLINE.plusSeconds(7200)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Snapshot(10, 1, "", Status.PENDING_L1, 4, DEADLINE, null, DEADLINE, DEADLINE.plusSeconds(7200)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Actor(0, "SPEE", ALL)).isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertNoop(Decision decision, Status status) {
        assertThat(decision.changed()).isFalse();
        assertThat(decision.action()).isEqualTo(Action.NOOP);
        assertThat(decision.from()).isEqualTo(status);
        assertThat(decision.to()).isEqualTo(status);
        assertThat(decision.expectedVersion()).isEqualTo(4);
        assertThat(decision.resultingVersion()).isEqualTo(4);
        assertThat(decision.effect()).isEqualTo(Effect.NONE);
        assertThat(decision.occurredAt()).isNull();
    }

    @Test
    void approvedOwnerCanCancelOrEndEarlyOnlyUntilEnd() {
        Snapshot app = snapshot(Status.APPROVED);
        Actor owner = actor(1, null);
        Decision before = at(app.startsAt().minusNanos(1)).cancel(app, owner, 4);
        assertThat(before.to()).isEqualTo(Status.CANCELLING);
        assertThat(before.effect()).isEqualTo(Effect.RELEASE_REQUIRED);
        for (Instant now : new Instant[]{app.startsAt(), app.endsAt().minusNanos(1)}) {
            Decision during = at(now).cancel(app, owner, 4);
            assertThat(during.to()).isEqualTo(Status.ENDING_EARLY);
            assertThat(during.effect()).isEqualTo(Effect.RELEASE_REQUIRED);
        }
        expectFailure(CommonErrorCode.CONFLICT, () -> at(app.endsAt()).cancel(app, owner, 4));
        expectFailure(CommonErrorCode.CONFLICT, () -> rules.cancel(app, owner, 3));
    }

    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"CANCELLING", "ENDING_EARLY", "ENDED_EARLY"})
    void releaseRetryDoesNotSendAnotherCommand(Status status) {
        assertNoop(rules.cancel(snapshot(status), actor(1, null), 3), status);
    }

    private static ApprovalRules at(Instant now) {
        return new ApprovalRules(Clock.fixed(now, ZoneOffset.UTC));
    }

    private static Snapshot snapshot(Status status) {
        return new Snapshot(10, 1, "SPEE", status, 4, DEADLINE,
                status == Status.PENDING_L1 ? null : 2L, DEADLINE, DEADLINE.plusSeconds(7200));
    }

    private static Actor actor(long userId, String department, String... permissions) {
        return new Actor(userId, department, Set.of(permissions));
    }

    private static void expectFailure(CommonErrorCode code,
                                      org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(code));
    }
}
