package edu.fudan.campus.maintenance.repair;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

import java.util.Set;

/** Trusted application identity; an HTTP adapter must construct it only after authentication. */
public record WorkOrderActor(String userId, String displayName, Set<String> permissions) {
    public static final String REPORT = "maintenance:report";
    public static final String READ_SELF = "maintenance:read:self";
    public static final String READ_ASSIGNED = "maintenance:read:assigned";
    public static final String READ_ALL = "maintenance:read:all";
    public static final String DISPATCH = "maintenance:dispatch";
    public static final String WORK = "maintenance:work";

    public WorkOrderActor {
        if (userId == null || !userId.matches("[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("User ID must be a canonical positive BIGINT");
        }
        try {
            Long.parseLong(userId);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("User ID exceeds BIGINT range");
        }
        if (displayName != null && displayName.codePointCount(0, displayName.length()) > 100) {
            throw new IllegalArgumentException("Display name exceeds 100 characters");
        }
        permissions = Set.copyOf(permissions);
    }

    public void require(String permission) {
        if (!permissions.contains(permission)) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        }
    }

    public void requireReader() {
        if (!permissions.contains(READ_SELF) && !permissions.contains(READ_ASSIGNED)
                && !permissions.contains(READ_ALL)) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        }
    }

    public boolean canRead(WorkOrder order) {
        return permissions.contains(READ_ALL)
                || (permissions.contains(READ_SELF) && userId.equals(order.reporterId()))
                || (permissions.contains(READ_ASSIGNED) && userId.equals(order.assigneeId()));
    }

    /** Future worker commands must also compare the order version in their write transaction. */
    public void requireCurrentWorker(WorkOrder order) {
        require(WORK);
        if (!canRead(order)) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND);
        }
        if (!userId.equals(order.assigneeId())) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        }
    }
}
