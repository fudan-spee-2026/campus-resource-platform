package edu.fudan.campus.maintenance.dispatch;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

/** Internal command. Null reason is allowed only for the first assignment. */
public record AssignWorkOrder(String assigneeId, long expectedVersion, String reason) {
    public AssignWorkOrder {
        if (assigneeId == null || !assigneeId.matches("[1-9][0-9]{0,18}")) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "维修人员 ID 不合法");
        }
        try {
            Long.parseLong(assigneeId);
        } catch (NumberFormatException e) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "维修人员 ID 不合法");
        }
        if (expectedVersion < 0 || expectedVersion == Long.MAX_VALUE) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "工单版本不合法");
        }
        reason = reason == null ? null : reason.strip();
        if (reason != null && reason.codePointCount(0, reason.length()) > 500) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "派单原因最多 500 字符");
        }
        if (reason != null && reason.isBlank()) {
            reason = null;
        }
    }
}
