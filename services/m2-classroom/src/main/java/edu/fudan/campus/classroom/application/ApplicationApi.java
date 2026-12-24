package edu.fudan.campus.classroom.application;

import com.fasterxml.jackson.annotation.JsonIgnore;
import edu.fudan.campus.classroom.audit.OperationActor;
import edu.fudan.campus.classroom.history.ApplicationHistoryRules;
import edu.fudan.campus.classroom.history.ApplicationHistoryRules.Kind;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.classroom.approval.ApprovalRules;
import edu.fudan.campus.classroom.approval.ApprovalRules.*;
import edu.fudan.campus.classroom.auth.IdentityAccess;
import edu.fudan.campus.classroom.integration.*;
import edu.fudan.campus.classroom.rbac.AuthorizationMapper;
import edu.fudan.campus.classroom.space.SpaceDirectory;
import edu.fudan.campus.common.contract.RoomBlockRequest;
import edu.fudan.campus.common.exception.*;
import edu.fudan.campus.common.response.ApiResponse;
import edu.fudan.campus.common.security.CampusHttp;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpClientErrorException;
import java.time.*;
import java.util.*;
import java.util.stream.IntStream;
import static edu.fudan.campus.common.response.ApiResponse.ok;
import static edu.fudan.campus.common.security.Actor.current;

@RestController
public class ApplicationApi {
    private final JdbcTemplate db;
    private final IdentityAccess access;
    private final AuthorizationMapper permissions;
    private final SpaceDirectory spaces;
    private final Clock clock;
    private final ApplicationRules input;
    private final ApprovalRules rules;
    private final ApplicationHistoryRules history;
    private final OutboxStore outbox;
    private final OutboxExecutor worker;
    private final CampusHttp http;
    private final ObjectMapper json;

    public ApplicationApi(JdbcTemplate db, IdentityAccess access, AuthorizationMapper permissions, SpaceDirectory spaces,
                          Clock clock, OutboxStore outbox, PlatformTransactionManager manager, CampusHttp http, ObjectMapper json) {
        this.db = db;
        this.access = access;
        this.permissions = permissions;
        this.spaces = spaces;
        this.clock = clock;
        this.input = new ApplicationRules(clock);
        this.rules = new ApprovalRules(clock);
        this.history = new ApplicationHistoryRules(clock);
        this.outbox = outbox;
        this.worker = new OutboxExecutor(outbox, manager);
        this.http = http;
        this.json = json;
    }

    record Submission(Long roomId, LocalDate date, Integer startHour, Integer endHour, String purpose) {}
    record Review(@NotNull Long expectedVersion, String comment) {}
    record Application(String id, String applicantId, long roomId, String roomName, LocalDate date, int startHour,
                       int endHour, String purpose, Status status, long version, LocalDateTime expiresAt,
                       @JsonIgnore String department, @JsonIgnore Long firstApprover, @JsonIgnore String fingerprint) {
        long key() { return Long.parseLong(id); }
        Snapshot snapshot() {
            var zone = ZoneId.of("Asia/Shanghai");
            var midnight = date.atStartOfDay(zone);
            return new Snapshot(key(), Long.parseLong(applicantId), department, status, version,
                    expiresAt.atZone(zone).toInstant(), firstApprover,
                    midnight.plusHours(startHour).toInstant(), midnight.plusHours(endHour).toInstant());
        }
    }

    private static final RowMapper<Application> ROW = (r,n) -> new Application(r.getString("id"),
            r.getString("applicant_id"), r.getLong("room_id"), r.getString("room_name"),
            r.getObject("date",LocalDate.class), r.getInt("start_hour"), r.getInt("end_hour"), r.getString("purpose"),
            Status.valueOf(r.getString("status")),r.getLong("version"),r.getObject("expires_at",LocalDateTime.class),
            r.getString("department"),r.getObject("first_approver", Long.class),r.getString("fingerprint"));

    private Application find(long id, boolean lock) {
        return db.query("SELECT * FROM room_application WHERE id=?" + (lock ? " FOR UPDATE" : ""), ROW, id)
                .stream().findFirst().orElseThrow(() -> new BusinessException(CommonErrorCode.NOT_FOUND));
    }

    @PostMapping("/applications")
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public ApiResponse<?> submit(@RequestHeader("Idempotency-Key") String key, @RequestBody Submission body) {
        var user = access.requirePermission(current().userId(), "classroom:apply");
        if (user.getDepartmentCode() == null) throw new BusinessException(CommonErrorCode.BAD_REQUEST,"须先设置申请人院系");
        var data = input.prepare(body.roomId(),body.date(),body.startHour(),body.endHour(),body.purpose());
        String fingerprint = ApplicationPayloadFingerprint.sha256(data);
        input.requireIdempotencyKey(key);
        var space = spaces.get(data.roomId());
        if (!space.available(user.getDepartmentCode(), data.startHour(), data.endHour()))
            throw new BusinessException(CommonErrorCode.FORBIDDEN, "教室未开放或不属于本院系");
        db.update("""
            INSERT INTO room_application(applicant_id,department,room_id,room_name,date,start_hour,end_hour,purpose,
                status,expires_at,request_id,fingerprint) VALUES(?,?,?,?,?,?,?,?,'PENDING_L1',?,?,?)
            ON DUPLICATE KEY UPDATE id=LAST_INSERT_ID(id)
            """,user.getId(),user.getDepartmentCode(),space.id(),space.name(),data.date(),data.startHour(),
                data.endHour(),data.purpose(),LocalDateTime.ofInstant(data.expiresAt(),clock.getZone()),key,fingerprint);
        var app = find(db.queryForObject("SELECT LAST_INSERT_ID()",Long.class), true);
        if (!app.fingerprint().equals(fingerprint)) throw new BusinessException(CommonErrorCode.CONFLICT);
        if (app.version() == 0) {
            var event = history.submitted(app.key(),OperationActor.user(user.getId()),UUID.randomUUID());
            record(event,null);
        }
        return ok(app);
    }

    private void record(ApplicationHistoryRules.Event event, String comment) {
        db.update("""
            INSERT INTO application_history VALUES(?,?,?,?,?,?)
            ON DUPLICATE KEY UPDATE version=application_history.version
            """,event.applicationId(),event.version(),event.kind().name(),event.actor().operatorId(),comment,
                LocalDateTime.ofInstant(event.occurredAt(),clock.getZone()));
    }

    private Actor actor() {
        var user = access.requireActive(current().userId());
        return new Actor(user.getId(),user.getDepartmentCode(),Set.copyOf(permissions.findEffectivePermissionCodes(user.getId())));
    }

    @GetMapping({"/applications/mine","/approvals/pending"})
    public ApiResponse<?> list(jakarta.servlet.http.HttpServletRequest request, @RequestParam(defaultValue="1") int page,
                               @RequestParam(defaultValue="50") int size) {
        if (page < 1 || size < 1 || size > 100) throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        var user = actor();
        boolean review = request.getRequestURI().endsWith("/pending");
        String filter = " WHERE applicant_id=?";
        List<Object> params = new ArrayList<>();
        params.add(user.userId());
        if (review) {
            boolean first = user.permissions().contains("classroom:approve:l1");
            boolean second = user.permissions().contains("classroom:approve:l2");
            if (!first && !second) throw new BusinessException(CommonErrorCode.FORBIDDEN);
            filter = """
                 WHERE applicant_id<>? AND expires_at>? AND ((status='PENDING_L1' AND ? AND department=?)
                 OR (status='PENDING_L2' AND ? AND first_approver<>?))
                """;
            Collections.addAll(params, LocalDateTime.now(clock), first, user.departmentCode(), second, user.userId());
        }
        long count = db.queryForObject("SELECT COUNT(*) FROM room_application"+filter,Long.class,params.toArray());
        Collections.addAll(params,size,(long)(page-1)*size);
        var rows = db.query("SELECT * FROM room_application"+filter+" ORDER BY id DESC LIMIT ? OFFSET ?",ROW,params.toArray());
        return ok(Map.of("total",count,"records",rows));
    }

    enum DecisionFilter { APPROVE, REJECT }
    record Reviewed(Application application, int level, DecisionFilter decision, String comment,
                    LocalDateTime reviewedAt) {}

    @GetMapping("/approvals/reviewed")
    @Transactional(readOnly = true)
    public ApiResponse<?> reviewed(@RequestParam(defaultValue="1") int page,
                                   @RequestParam(defaultValue="10") int size,
                                   @RequestParam(required=false) LocalDate date,
                                   @RequestParam(defaultValue="") String room,
                                   @RequestParam(required=false) DecisionFilter decision) {
        if (page < 1 || size < 1 || size > 100 || room.length() > 64)
            throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        var user = actor();
        boolean first = user.permissions().contains("classroom:approve:l1");
        boolean second = user.permissions().contains("classroom:approve:l2");
        if (!first && !second) throw new BusinessException(CommonErrorCode.FORBIDDEN);

        // Only the acting reviewer, within their current scope. A rejection can occur at either level.
        String from = """
                FROM application_history h JOIN room_application a ON a.id=h.application_id
                WHERE h.operator_id=? AND h.event_type IN ('LEVEL_ONE_APPROVED','LEVEL_TWO_APPROVED','REJECTED')
                  AND ((? AND a.department=? AND h.version=1)
                    OR (? AND a.first_approver IS NOT NULL AND h.version=2))
                """;
        List<Object> args = new ArrayList<>();
        Collections.addAll(args, Long.toString(user.userId()), first, user.departmentCode(), second);
        if (date != null) {
            from += " AND h.created_at>=? AND h.created_at<?";
            Collections.addAll(args, date.atStartOfDay(), date.plusDays(1).atStartOfDay());
        }
        if (!room.isBlank()) {
            from += " AND INSTR(a.room_name,?)>0";
            args.add(room.strip());
        }
        if (decision != null) {
            from += " AND (h.event_type='REJECTED')=?";
            args.add(decision == DecisionFilter.REJECT);
        }
        long total = db.queryForObject("SELECT COUNT(*) " + from, Long.class, args.toArray());
        Collections.addAll(args, size, (long) (page - 1) * size);
        var records = db.query("""
                SELECT a.*, h.version AS review_level, h.event_type, h.comment, h.created_at
                """ + from + " ORDER BY h.created_at DESC, a.id DESC LIMIT ? OFFSET ?",
                (rs, n) -> new Reviewed(ROW.mapRow(rs, n), rs.getInt("review_level"),
                        "REJECTED".equals(rs.getString("event_type")) ? DecisionFilter.REJECT : DecisionFilter.APPROVE,
                        rs.getString("comment"), rs.getObject("created_at", LocalDateTime.class)), args.toArray());
        return ok(Map.of("total", total, "records", records));
    }

    @GetMapping("/applications/{id}/history")
    public ApiResponse<?> history(@PathVariable long id) {
        var app = find(id,false);
        var user = actor();
        var grants = user.permissions();
        if (user.userId() != Long.parseLong(app.applicantId()) && !grants.contains("classroom:read:all")
                && !(grants.contains("classroom:approve:l1") && app.department().equals(user.departmentCode()))
                && !(grants.contains("classroom:approve:l2") && app.firstApprover()!=null))
            throw new BusinessException(CommonErrorCode.NOT_FOUND);
        return ok(db.queryForList("""
                SELECT event_type AS type,comment,operator_id AS operatorId,created_at AS createdAt
                FROM application_history WHERE application_id=? ORDER BY version
                """,id));
    }

    @PostMapping("/applications/{id}/{action:approve|reject|cancel}")
    @Transactional
    public ApiResponse<?> decide(@PathVariable long id,@PathVariable String action,@Valid @RequestBody Review body) {
        var app = find(id,true);
        var actor = actor();
        Decision result = switch (action) {
            case "approve" -> rules.approve(app.snapshot(),actor,body.expectedVersion());
            case "reject" -> rules.reject(app.snapshot(),actor,body.expectedVersion(),body.comment());
            default -> rules.cancel(app.snapshot(),actor,body.expectedVersion());
        };
        if (result.changed()) {
            String comment = body.comment();
            if (result.action() == Action.REJECT) {
                // ApprovalRules 已去除首尾空白并按 Unicode 码点校验驳回意见。
                comment = result.comment();
            } else if (comment != null && comment.codePointCount(0, comment.length()) > 500) {
                throw new BusinessException(CommonErrorCode.BAD_REQUEST);
            }
            change(app,result.to(),result.operatorId(),comment);
            if (result.effect()==Effect.BLOCK_REQUIRED) send(app,"BLOCK",app.startHour());
            if (result.effect()==Effect.RELEASE_REQUIRED) {
                // 在本地事务内冻结释放范围。即使重试跨整点，也必须使用原命令和原时段。
                int first = result.to() == Status.ENDING_EARLY
                        ? result.occurredAt().atZone(clock.getZone()).getHour() : app.startHour();
                send(app,"RELEASE",first);
            }
        }
        return ok(find(id,false));
    }

    private void change(Application app, Status next, Long operator, String comment) {
        if (db.update("""
                UPDATE room_application SET status=?,version=version+1,first_approver=COALESCE(?,first_approver)
                WHERE id=? AND version=?
                """,next.name(),next==Status.PENDING_L2 ? operator : null,app.id(),app.version())!=1)
            throw new BusinessException(CommonErrorCode.CONFLICT);
        Kind kind = switch (next) {
            case PENDING_L2 -> Kind.LEVEL_ONE_APPROVED;
            case CONFIRMING -> Kind.LEVEL_TWO_APPROVED;
            case APPROVED -> Kind.CONFIRMED;
            case CANCELLED -> app.status() == Status.CANCELLING ? Kind.RESERVATION_CANCELLED : Kind.CANCELLED;
            default -> Kind.valueOf(next.name());
        };
        var actor = operator == null ? OperationActor.system() : OperationActor.user(operator);
        record(history.recordChange(app.key(),kind,actor,app.status(),next,app.version(),app.version()+1,
                UUID.randomUUID()).orElseThrow(),comment);
        String event = "application:"+app.id()+":"+(app.version()+1);
        outbox.enqueue(new OutboxStore.Command(app.key(),"NOTIFY",event,app.version()+1,
                json.valueToTree(Map.of("eventId",event,"recipientId",app.applicantId(),"subject","教室申请状态更新",
                        "body",app.roomName()+" "+app.date()+" "+next)).toString()));
    }

    private void send(Application app, String action, int firstHour) {
        String ref = "m2:"+app.id()+":"+action+":"+(app.version()+1);
        var request = new RoomBlockRequest(app.roomId(),app.date(),IntStream.range(firstHour,app.endHour()).boxed().toList(),
                RoomBlockRequest.BlockAction.valueOf(action),ref);
        outbox.enqueue(new OutboxStore.Command(app.key(),action,ref,app.version()+1,json.valueToTree(request).toString()));
    }

    @Scheduled(fixedDelay=15000)
    @Transactional
    public void expire() {
        var due = db.query("""
            SELECT * FROM room_application WHERE status IN ('PENDING_L1','PENDING_L2','CONFIRMING')
            AND expires_at<=? ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED
            """, ROW,LocalDateTime.now(clock));
        due.forEach(this::expireOne);
    }

    private void expireOne(Application app) {
        var decision = rules.expire(app.snapshot());
        if (!decision.changed()) return;
        change(app,Status.EXPIRED,null,null);
        if (decision.effect()==Effect.RELEASE_REQUIRED) send(app,"RELEASE",app.startHour());
    }

    @Scheduled(fixedDelay=2000)
    public void deliver() {
        for (int i=0;i<30;i++) {
            var result = worker.runOnce(lease -> {
                var payload = json.readTree(lease.payloadJson());
                if ("NOTIFY".equals(lease.eventType())) {
                    http.call("m3",HttpMethod.POST,"/internal/notifications",payload);
                    return new OutboxExecutor.Acknowledged(() -> {});
                }
                boolean block = "BLOCK".equals(lease.eventType());
                if (block && find(lease.applicationId(),false).status()!=Status.CONFIRMING)
                    return new OutboxExecutor.Acknowledged(() -> {});
                try {
                    var response = http.call("m1",HttpMethod.POST,"/integration/rooms/block",payload);
                    if (!block) {
                        // 部分释放重放时，已用完的小时仍可能标为 BLOCKED，核对本条命令的回执。
                        if (!lease.commandId().equals(response.path("refId").asText())
                                || !Set.of("APPLIED","ALREADY_APPLIED").contains(response.path("result").asText())) {
                            throw new IllegalStateException("教室释放未确认");
                        }
                        return new OutboxExecutor.Acknowledged(() -> finishRelease(lease));
                    }
                    boolean applied = "BLOCKED".equals(response.path("occupancyStatus").asText());
                    return new OutboxExecutor.Acknowledged(() -> finish(lease,applied));
                } catch (HttpClientErrorException error) {
                    if (!block || !Set.of(404,409).contains(error.getStatusCode().value())) throw error;
                    return new OutboxExecutor.Acknowledged(() -> finish(lease,false));
                }
            });
            if (result==OutboxExecutor.Outcome.EMPTY || result==OutboxExecutor.Outcome.STORE_UNAVAILABLE) break;
        }
    }

    private void finishRelease(OutboxStore.Lease lease) {
        var app = find(lease.applicationId(),true);
        if (app.version()!=lease.aggregateVersion()) return;
        if (app.status()==Status.CANCELLING) change(app,Status.CANCELLED,null,null);
        else if (app.status()==Status.ENDING_EARLY) change(app,Status.ENDED_EARLY,null,null);
        // 超时补偿的 RELEASE 保留 EXPIRED 终态。
    }

    private void finish(OutboxStore.Lease lease,boolean applied) {
        var app = find(lease.applicationId(),true);
        if (app.status()!=Status.CONFIRMING || app.version()!=lease.aggregateVersion()) return;
        if (input.isExpired(app.snapshot().expiresAt())) expireOne(app);
        else change(app,applied ? Status.APPROVED : Status.CONFLICT,null,null);
    }
}
