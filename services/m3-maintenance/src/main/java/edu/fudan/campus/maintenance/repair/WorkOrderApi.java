package edu.fudan.campus.maintenance.repair;

import com.fasterxml.jackson.databind.JsonNode;
import edu.fudan.campus.common.exception.*;
import edu.fudan.campus.common.response.ApiResponse;
import edu.fudan.campus.common.security.*;
import edu.fudan.campus.maintenance.dispatch.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;
import static edu.fudan.campus.common.response.ApiResponse.ok;

@RestController
public class WorkOrderApi {
    private final WorkOrderService reporting;
    private final WorkOrderDispatchService dispatch;
    private final ResolutionService resolution;
    private final CampusHttp http;
    private final JdbcTemplate db;

    public WorkOrderApi(WorkOrderStore store, WorkOrderAssignmentStore assignments, CampusHttp http, JdbcTemplate db,
                        ResolutionService resolution, @Value("${campus.maintenance.sla:24h}") Duration sla) {
        this.http = http;
        this.db = db;
        this.resolution = resolution;
        reporting = new WorkOrderService(store,this::room,Clock.systemUTC());
        dispatch = new WorkOrderDispatchService(assignments,this::worker,Clock.systemUTC(),sla);
    }

    private WorkOrderActor actor() {
        var actor = Actor.current();
        return new WorkOrderActor(actor.id(),actor.name(),actor.permissions());
    }

    private RoomDirectory.RoomSnapshot room(long id) {
        for (JsonNode node : http.call("m2",HttpMethod.GET,"/internal/spaces",null)) {
            if (node.path("id").asLong()==id && node.path("status").asInt()==1)
                return new RoomDirectory.RoomSnapshot(id,node.path("name").asText());
        }
        throw new BusinessException(CommonErrorCode.NOT_FOUND,"教室不存在或未开放");
    }

    private MaintenanceUserDirectory.Eligibility worker(String id) {
        for (JsonNode node : workers().getData())
            if (id.equals(node.path("id").asText())) return new MaintenanceUserDirectory.Eligibility(id,true,true);
        return new MaintenanceUserDirectory.Eligibility(id,false,false);
    }

    @GetMapping("/maintenance/assignees")
    public ApiResponse<JsonNode> workers() {
        actor().require(WorkOrderActor.DISPATCH);
        return ok(http.call("m2",HttpMethod.GET,"/internal/workers",null));
    }

    record View(String id,long roomId,String roomName,String reporterId,String assigneeId,String description,
                WorkOrderStatus status,long version,Instant createdAt,Instant deadlineAt,Instant escalatedAt,
                Integer rating,String comment) {}
    record Entry(String type,String comment,String operatorId,Instant createdAt) {}

    private View view(WorkOrder o) {
        return db.queryForObject("SELECT escalated_at,rating,comment FROM work_order WHERE id=?", (r,n) -> {
            var escalated = r.getObject(1,LocalDateTime.class);
            return new View(Long.toString(o.id()),o.roomId(),o.roomName(),o.reporterId(),o.assigneeId(),o.description(),
                    o.status(),o.version(),o.createdAt(),o.deadlineAt(),escalated==null?null:escalated.toInstant(ZoneOffset.UTC),
                    r.getObject(2,Integer.class),r.getString(3));
        }, o.id());
    }

    @PostMapping("/work-orders")
    public ApiResponse<?> report(@RequestBody CreateWorkOrder body) {
        return ok(view(reporting.create(actor(),body)));
    }

    @GetMapping("/work-orders")
    public ApiResponse<?> list(@RequestParam(defaultValue="SELF") WorkOrderQuery.Scope scope,
                               @RequestParam(required=false) WorkOrderStatus status, @RequestParam(required=false) Long roomId,
                               @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="50") int size) {
        var result = reporting.list(actor(),new WorkOrderQuery(scope,status,roomId,page,size));
        return ok(Map.of("total",result.total(),"records",result.items().stream().map(this::view).toList()));
    }

    @GetMapping("/work-orders/{id}")
    public ApiResponse<?> detail(@PathVariable long id) {
        var result = reporting.detail(actor(),id);
        var history = result.history().stream().map(h -> new Entry(h.action(),h.reason(),h.operatorId(),h.occurredAt())).toList();
        return ok(Map.of("order",view(result.order()),"history",history));
    }

    record Assignment(@NotNull Long expectedVersion,String assigneeId,String reason) {}

    @PostMapping("/work-orders/{id}/assignment")
    public ApiResponse<?> assign(@PathVariable long id,@Valid @RequestBody Assignment body) {
        return ok(view(dispatch.assign(actor(),id,new AssignWorkOrder(body.assigneeId(),body.expectedVersion(),body.reason()))));
    }

    @PostMapping("/work-orders/{id}/{action:start|completion|acceptance|evaluation}")
    public ApiResponse<?> change(@PathVariable long id,@PathVariable String action,@Valid @RequestBody ResolutionService.Input input) {
        var o = reporting.detail(actor(),id).order();
        resolution.apply(o,actor(),action,input);
        if ("start".equals(action) || "ACCEPT".equals(input.decision())) resolution.sync(id);
        return ok(view(reporting.detail(actor(),id).order()));
    }
}
