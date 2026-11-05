package edu.fudan.campus.maintenance.repair;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

import java.time.Instant;

/** Internal model, not an HTTP response DTO. */
public record WorkOrder(long id, long roomId, String roomName, String reporterId,
                        String reporterName, String assigneeId, String description,
                        String clientRequestId, String requestHash, WorkOrderStatus status,
                        long version, Instant createdAt, Instant firstAssignedAt, Instant deadlineAt) {
    public WorkOrder replay(CreateWorkOrder command) {
        if (!requestHash.equals(command.requestHash())) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "同一请求标识不能用于不同报修内容");
        }
        return this;
    }
}
