package edu.fudan.campus.maintenance.repair;

import java.time.Instant;

public record WorkOrderHistory(long id, long workOrderId, String action, String operatorId,
                               WorkOrderStatus toStatus, Instant occurredAt,
                               WorkOrderStatus fromStatus, String fromAssigneeId,
                               String toAssigneeId, String reason, Long resultingVersion) {
}
