package edu.fudan.campus.maintenance.repair;

import java.time.Instant;
import java.util.Optional;

public interface WorkOrderStore {
    Optional<WorkOrder> findByRequest(String reporterId, String clientRequestId);

    /** Atomically creates an order and its first history, or replays the existing identical request. */
    WorkOrder create(WorkOrderActor actor, CreateWorkOrder command,
                     RoomDirectory.RoomSnapshot room, Instant now);

    Optional<WorkOrderDetails> findDetails(long id);

    /** The database must apply the scope to BOTH rows and total count. */
    WorkOrderPage search(WorkOrderActor actor, WorkOrderQuery query);
}
