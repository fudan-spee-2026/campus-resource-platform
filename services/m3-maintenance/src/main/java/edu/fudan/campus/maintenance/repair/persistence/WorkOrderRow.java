package edu.fudan.campus.maintenance.repair.persistence;

import edu.fudan.campus.maintenance.repair.WorkOrder;
import edu.fudan.campus.maintenance.repair.WorkOrderStatus;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** MyBatis field-mapped persistence row; timestamps are explicitly stored as UTC wall time. */
public class WorkOrderRow {
    public Long id;
    public long roomId;
    public String roomName;
    public String reporterId;
    public String reporterName;
    public String assigneeId;
    public String description;
    public String clientRequestId;
    public String requestHash;
    public WorkOrderStatus status;
    public long version;
    public LocalDateTime createdAt;
    public LocalDateTime firstAssignedAt;
    public LocalDateTime deadlineAt;

    WorkOrder toDomain() {
        return new WorkOrder(id, roomId, roomName, reporterId, reporterName, assigneeId,
                description, clientRequestId, requestHash, status, version,
                createdAt.toInstant(ZoneOffset.UTC),
                firstAssignedAt == null ? null : firstAssignedAt.toInstant(ZoneOffset.UTC),
                deadlineAt == null ? null : deadlineAt.toInstant(ZoneOffset.UTC));
    }
}
