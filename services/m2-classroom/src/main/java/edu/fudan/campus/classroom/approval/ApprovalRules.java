package edu.fudan.campus.classroom.approval;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * Pure M2-private decisions: no persistence, authentication, scheduling or HTTP.
 * The caller must load a visible application and obtain the actor's current DB grants.
 * Applying a changed decision later requires status/version CAS and transactional history/outbox.
 */
public final class ApprovalRules {
    private static final String LEVEL_ONE = "classroom:approve:l1";
    private static final String LEVEL_TWO = "classroom:approve:l2";
    private final Clock clock;

    public ApprovalRules(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Decision approve(Snapshot application, Actor actor, long expectedVersion) {
        Instant now = requireReview(application, actor, expectedVersion);
        boolean firstLevel = application.status() == Status.PENDING_L1;
        return changed(application, firstLevel ? Status.PENDING_L2 : Status.CONFIRMING,
                Action.APPROVE, actor.userId(), now, null,
                firstLevel ? Effect.NONE : Effect.BLOCK_REQUIRED);
    }

    public Decision reject(Snapshot application, Actor actor, long expectedVersion, String comment) {
        Instant now = requireReview(application, actor, expectedVersion);
        if (comment == null || !StandardCharsets.UTF_8.newEncoder().canEncode(comment)) {
            throw failure(CommonErrorCode.BAD_REQUEST, "须提供合法的驳回意见");
        }
        String normalized = comment.strip();
        if (normalized.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                || normalized.codePointCount(0, normalized.length()) > 500) {
            throw failure(CommonErrorCode.BAD_REQUEST, "驳回意见须为 1 至 500 个字符");
        }
        return changed(application, Status.REJECTED, Action.REJECT, actor.userId(), now,
                normalized, Effect.NONE);
    }

    public Decision cancel(Snapshot application, Actor actor, long expectedVersion) {
        Objects.requireNonNull(application, "application");
        Objects.requireNonNull(actor, "actor");
        requireVersionShape(expectedVersion);
        if (actor.userId() != application.applicantId()) {
            throw failure(CommonErrorCode.NOT_FOUND, "申请不可访问");
        }
        // Owner retry returns the existing cancellation, even after its former deadline.
        if (application.status().cancellationStarted()) {
            return unchanged(application, actor.userId());
        }
        checkVersion(application, expectedVersion);
        Instant now = clock.instant();
        if (application.status() == Status.APPROVED) {
            // 审批截止时间在此阶段已经失效，使用实际预约区间 [start, end)。
            if (!now.isBefore(application.endsAt())) {
                throw failure(CommonErrorCode.CONFLICT, "预约已结束，不能取消");
            }
            Status next = now.isBefore(application.startsAt()) ? Status.CANCELLING : Status.ENDING_EARLY;
            return changed(application, next, Action.CANCEL, actor.userId(), now, null, Effect.RELEASE_REQUIRED);
        }
        requireLivePendingReview(application, now);
        return changed(application, Status.CANCELLED, Action.CANCEL, actor.userId(), now, null, Effect.NONE);
    }

    /** Internal system decision only. A scanner/transactional executor is not provided here. */
    public Decision expire(Snapshot application) {
        Objects.requireNonNull(application, "application");
        Instant now = clock.instant();
        if (!application.status().expirable() || now.isBefore(application.expiresAt())) {
            return unchanged(application, null);
        }
        return changed(application, Status.EXPIRED, Action.EXPIRE, null, now, null,
                application.status() == Status.CONFIRMING ? Effect.RELEASE_REQUIRED : Effect.NONE);
    }

    private Instant requireReview(Snapshot application, Actor actor, long expectedVersion) {
        Objects.requireNonNull(application, "application");
        Objects.requireNonNull(actor, "actor");
        checkVersion(application, expectedVersion);
        Instant now = clock.instant();
        requireLivePendingReview(application, now);
        boolean firstLevel = application.status() == Status.PENDING_L1;
        if (!actor.permissions().contains(firstLevel ? LEVEL_ONE : LEVEL_TWO)) {
            throw failure(CommonErrorCode.FORBIDDEN, "无当前层级审批权限");
        }
        if (firstLevel && !application.applicantDepartment().equals(actor.departmentCode())) {
            throw failure(CommonErrorCode.NOT_FOUND, "申请不可访问");
        }
        if (actor.userId() == application.applicantId()) {
            throw failure(CommonErrorCode.FORBIDDEN, "不能审批本人申请");
        }
        if (!firstLevel && actor.userId() == application.firstApproverId().longValue()) {
            throw failure(CommonErrorCode.FORBIDDEN, "两个审批层级须由不同用户处理");
        }
        return now;
    }

    private static void requireLivePendingReview(Snapshot application, Instant now) {
        if (!application.status().pendingReview() || !now.isBefore(application.expiresAt())) {
            throw failure(CommonErrorCode.CONFLICT, "申请已到期或不在待审批状态");
        }
    }

    private static void requireVersionShape(long expectedVersion) {
        if (expectedVersion < 0) {
            throw failure(CommonErrorCode.BAD_REQUEST, "expectedVersion 不得为负数");
        }
    }

    private static void checkVersion(Snapshot application, long expectedVersion) {
        requireVersionShape(expectedVersion);
        if (application.version() != expectedVersion) {
            throw failure(CommonErrorCode.CONFLICT, "申请已变化，请刷新后重试");
        }
    }

    private static Decision changed(Snapshot application, Status next, Action action, Long operator,
                                    Instant now, String comment, Effect effect) {
        return new Decision(action, application.status(), next, application.version(),
                Math.addExact(application.version(), 1), operator, now, comment, effect);
    }

    private static Decision unchanged(Snapshot application, Long operator) {
        return new Decision(Action.NOOP, application.status(), application.status(), application.version(),
                application.version(), operator, null, null, Effect.NONE);
    }

    private static BusinessException failure(CommonErrorCode code, String message) {
        return new BusinessException(code, message);
    }

    /** Internal vocabulary from the M2 plan; not a frozen public/remote status contract. */
    public enum Status {
        PENDING_L1, PENDING_L2, CONFIRMING, APPROVED, REJECTED, CANCELLED, EXPIRED, CONFLICT,
        CANCELLING, ENDING_EARLY, ENDED_EARLY;

        private boolean cancellationStarted() {
            return this == CANCELLED || this == CANCELLING || this == ENDING_EARLY || this == ENDED_EARLY;
        }

        private boolean pendingReview() {
            return this == PENDING_L1 || this == PENDING_L2;
        }

        private boolean expirable() {
            return pendingReview() || this == CONFIRMING;
        }
    }

    public enum Action { APPROVE, REJECT, CANCEL, EXPIRE, NOOP }

    /** Required transactional intent, never evidence that the remote effect happened. */
    public enum Effect { NONE, BLOCK_REQUIRED, RELEASE_REQUIRED }

    /** Load from M2 persistence/history later; never deserialize this from a client. */
    public record Snapshot(long applicationId, long applicantId, String applicantDepartment,
                           Status status, long version, Instant expiresAt, Long firstApproverId,
                           Instant startsAt, Instant endsAt) {
        public Snapshot {
            if (applicationId <= 0 || applicantId <= 0 || version < 0
                    || applicantDepartment == null || applicantDepartment.isBlank()) {
                throw new IllegalArgumentException("Invalid persisted application snapshot");
            }
            if (!startsAt.isBefore(endsAt)) throw new IllegalArgumentException("Invalid booking interval");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(expiresAt, "expiresAt");
            if (firstApproverId != null && firstApproverId <= 0) {
                throw new IllegalArgumentException("Invalid first approver");
            }
            if (status == Status.PENDING_L2 && firstApproverId == null) {
                throw new IllegalArgumentException("Pending level two requires a recorded level one approver");
            }
        }
    }

    /** Trusted current grants, supplied by an authenticated service layer, not JWT claims alone. */
    public record Actor(long userId, String departmentCode, Set<String> permissions) {
        public Actor {
            if (userId <= 0) {
                throw new IllegalArgumentException("Invalid actor");
            }
            permissions = Set.copyOf(permissions);
        }
    }

    /** No writes occurred. NOOP must not produce new history/outbox/version changes. */
    public record Decision(Action action, Status from, Status to, long expectedVersion, long resultingVersion,
                           Long operatorId, Instant occurredAt, String comment, Effect effect) {
        public boolean changed() {
            return action != Action.NOOP;
        }
    }
}
