package edu.fudan.campus.maintenance.repair.persistence;

import edu.fudan.campus.maintenance.repair.CreateWorkOrder;
import edu.fudan.campus.maintenance.repair.RoomDirectory;
import edu.fudan.campus.maintenance.repair.WorkOrder;
import edu.fudan.campus.maintenance.repair.WorkOrderActor;
import edu.fudan.campus.maintenance.repair.WorkOrderDetails;
import edu.fudan.campus.maintenance.repair.WorkOrderPage;
import edu.fudan.campus.maintenance.repair.WorkOrderQuery;
import edu.fudan.campus.maintenance.repair.WorkOrderStatus;
import edu.fudan.campus.maintenance.repair.WorkOrderStore;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

@Repository
public class MyBatisWorkOrderStore implements WorkOrderStore {
    private final WorkOrderSqlMapper mapper;

    public MyBatisWorkOrderStore(WorkOrderSqlMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<WorkOrder> findByRequest(String reporterId, String clientRequestId) {
        return Optional.ofNullable(mapper.findByRequest(reporterId, clientRequestId))
                .map(WorkOrderRow::toDomain);
    }

    @Override
    @Transactional
    public WorkOrder create(WorkOrderActor actor, CreateWorkOrder command,
                            RoomDirectory.RoomSnapshot room, Instant now) {
        var row = new WorkOrderRow();
        row.roomId = room.id();
        row.roomName = room.name();
        row.reporterId = actor.userId();
        row.reporterName = actor.displayName();
        row.description = command.description();
        row.clientRequestId = command.clientRequestId();
        row.requestHash = command.requestHash();
        row.status = WorkOrderStatus.REPORTED;
        row.createdAt = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        try {
            mapper.insert(row);
        } catch (DuplicateKeyException duplicate) {
            // No read precedes INSERT inside this transaction: the first consistent read sees
            // the winner committed before MySQL reported the duplicate, even under REPEATABLE READ.
            var winner = mapper.findByRequest(actor.userId(), command.clientRequestId());
            if (winner == null) {
                throw duplicate;
            }
            return winner.toDomain().replay(command);
        }
        mapper.insertCreationHistory(row);
        return row.toDomain();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<WorkOrderDetails> findDetails(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(row -> new WorkOrderDetails(
                row.toDomain(), mapper.history(id).stream()
                .map(WorkOrderSqlMapper.HistoryRow::toDomain).toList()));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WorkOrderPage search(WorkOrderActor actor, WorkOrderQuery query) {
        long total = mapper.count(actor.userId(), query);
        var items = mapper.list(actor.userId(), query, query.offset()).stream()
                .map(WorkOrderRow::toDomain).toList();
        return new WorkOrderPage(items, total, query.page(), query.size());
    }
}
