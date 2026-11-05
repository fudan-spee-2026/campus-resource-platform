package edu.fudan.campus.maintenance.dispatch;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import edu.fudan.campus.maintenance.repair.WorkOrder;
import edu.fudan.campus.maintenance.repair.WorkOrderActor;
import edu.fudan.campus.maintenance.repair.WorkOrderStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Internal application core; authentication and the real M2 adapter await contract review. */
public final class WorkOrderDispatchService {
    private final WorkOrderAssignmentStore store;
    private final MaintenanceUserDirectory users;
    private final Clock clock;
    private final Duration assignmentSla;

    /** SLA is supplied by the caller; this slice does not freeze a cross-team/default SLA policy. */
    public WorkOrderDispatchService(WorkOrderAssignmentStore store, MaintenanceUserDirectory users,
                                    Clock clock, Duration assignmentSla) {
        this.store = Objects.requireNonNull(store);
        this.users = Objects.requireNonNull(users);
        this.clock = Objects.requireNonNull(clock);
        this.assignmentSla = Objects.requireNonNull(assignmentSla);
        if (assignmentSla.isNegative() || assignmentSla.isZero()
                || assignmentSla.getNano() % 1_000_000 != 0) {
            throw new IllegalArgumentException("Assignment SLA must be positive whole milliseconds");
        }
    }

    public WorkOrder assign(WorkOrderActor actor, long id, AssignWorkOrder command) {
        actor.require(WorkOrderActor.DISPATCH);
        actor.requireReader();
        if (id <= 0) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        }
        var before = store.findForAssignment(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND));
        if (!actor.canRead(before)) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND);
        }
        if (before.version() != command.expectedVersion()) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "工单已更新，请刷新后重试");
        }
        if (before.status() != WorkOrderStatus.REPORTED
                && before.status() != WorkOrderStatus.ASSIGNED
                && before.status() != WorkOrderStatus.IN_PROGRESS) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "当前状态不能派单");
        }
        if (command.assigneeId().equals(before.assigneeId())) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "不能改派给同一维修人员");
        }
        boolean firstAssignment = before.status() == WorkOrderStatus.REPORTED;
        if (!firstAssignment && command.reason() == null) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "改派原因不能为空");
        }
        if ((firstAssignment && (before.assigneeId() != null || before.firstAssignedAt() != null
                || before.deadlineAt() != null))
                || (!firstAssignment && (before.assigneeId() == null || before.firstAssignedAt() == null
                || before.deadlineAt() == null))) {
            throw new IllegalStateException("Inconsistent assignment snapshot");
        }

        // Network qualification check precedes the local transaction. Later M2 revocation is a
        // documented cross-service race; the database CAS still rejects any changed local order.
        var eligibility = users.checkWorker(command.assigneeId());
        if (eligibility == null || !command.assigneeId().equals(eligibility.userId())) {
            throw new IllegalStateException("Worker directory returned an invalid identity");
        }
        if (!eligibility.active() || !eligibility.canWork()) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "目标用户当前不具备维修资格");
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var deadline = firstAssignment ? now.plus(assignmentSla) : before.deadlineAt();
        return store.assign(before, actor, command, now, deadline);
    }
}
