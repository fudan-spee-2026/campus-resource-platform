package edu.fudan.campus.maintenance.repair;

import java.util.List;

public record WorkOrderPage(List<WorkOrder> items, long total, int page, int size) {
    public WorkOrderPage {
        items = List.copyOf(items);
    }
}
