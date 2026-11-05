package edu.fudan.campus.maintenance.dispatch;

import edu.fudan.campus.maintenance.repair.WorkOrder;
import edu.fudan.campus.maintenance.repair.WorkOrderActor;

import java.time.Instant;
import java.util.Optional;

public interface WorkOrderAssignmentStore {
    Optional<WorkOrder> findForAssignment(long id);

    /** CAS update, history and notification intent must commit together; no network inside. */
    WorkOrder assign(WorkOrder before, WorkOrderActor actor, AssignWorkOrder command,
                     Instant now, Instant firstDeadline);
}
