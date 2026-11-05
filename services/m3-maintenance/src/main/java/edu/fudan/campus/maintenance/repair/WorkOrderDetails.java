package edu.fudan.campus.maintenance.repair;

import java.util.List;

public record WorkOrderDetails(WorkOrder order, List<WorkOrderHistory> history) {
    public WorkOrderDetails {
        history = List.copyOf(history);
    }
}
