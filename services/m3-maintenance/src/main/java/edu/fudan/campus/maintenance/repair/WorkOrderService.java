package edu.fudan.campus.maintenance.repair;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Internal application service; HTTP/authentication wiring awaits the cross-team contract review. */
public final class WorkOrderService {
    private final WorkOrderStore store;
    private final RoomDirectory rooms;
    private final Clock clock;

    public WorkOrderService(WorkOrderStore store, RoomDirectory rooms, Clock clock) {
        this.store = Objects.requireNonNull(store);
        this.rooms = Objects.requireNonNull(rooms);
        this.clock = Objects.requireNonNull(clock);
    }

    public WorkOrder create(WorkOrderActor actor, CreateWorkOrder command) {
        actor.require(WorkOrderActor.REPORT);
        var existing = store.findByRequest(actor.userId(), command.clientRequestId());
        if (existing.isPresent()) {
            return existing.get().replay(command);
        }
        var room = rooms.requireRoom(command.roomId());
        if (room.id() != command.roomId()) {
            throw new IllegalStateException("Room directory returned a different room");
        }
        return store.create(actor, command, room, clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }

    public WorkOrderDetails detail(WorkOrderActor actor, long id) {
        actor.requireReader();
        if (id <= 0) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        }
        var details = store.findDetails(id)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND));
        if (!actor.canRead(details.order())) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND);
        }
        return details;
    }

    public WorkOrderPage list(WorkOrderActor actor, WorkOrderQuery query) {
        actor.require(switch (query.scope()) {
            case SELF -> WorkOrderActor.READ_SELF;
            case ASSIGNED -> WorkOrderActor.READ_ASSIGNED;
            case ALL -> WorkOrderActor.READ_ALL;
        });
        return store.search(actor, query);
    }

}
