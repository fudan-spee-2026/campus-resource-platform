package edu.fudan.campus.maintenance.repair;

import edu.fudan.campus.common.contract.SeatOffShelfRequest;
import edu.fudan.campus.common.exception.*;
import edu.fudan.campus.common.security.CampusHttp;
import edu.fudan.campus.maintenance.notification.MailQueue;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.*;
import java.util.*;
import static edu.fudan.campus.maintenance.repair.WorkOrderStatus.*;

@Service
public class ResolutionService {
    private final JdbcTemplate db;
    private final MailQueue mail;
    private final CampusHttp http;
    private final TransactionTemplate tx;

    public ResolutionService(JdbcTemplate db, MailQueue mail, CampusHttp http, TransactionTemplate tx) {
        this.db = db;
        this.mail = mail;
        this.http = http;
        this.tx = tx;
    }

    public record Input(@NotNull Long expectedVersion, @Size(max=500) String completionSummary,
                        String decision,@Size(max=500) String reason,Integer rating,@Size(max=500) String comment) {}

    @Transactional
    public void apply(WorkOrder order,WorkOrderActor actor,String action,Input body) {
        if (body.expectedVersion()!=order.version()) throw conflict();
        String user = actor.userId();
        long id = order.id();
        switch (action) {
            case "start" -> {
                actor.requireCurrentWorker(order);
                if (order.status()!=ASSIGNED || db.update("""
                        UPDATE work_order SET shelf_action='OFF_SHELF',shelf_retry_at=UTC_TIMESTAMP(3)
                        WHERE id=? AND version=? AND shelf_action IS NULL
                        """,id,order.version())!=1) throw conflict();
                // 确认 M1 下架成功后再进入维修中。待处理期间禁止改派。
                return;
            }
            case "completion" -> {
                actor.requireCurrentWorker(order);
                if (order.status()!=IN_PROGRESS) throw conflict();
                transition(order,PENDING_ACCEPTANCE,user,"COMPLETED",required(body.completionSummary()),null,null);
            }
            case "acceptance" -> {
                actor.require("maintenance:accept");
                if (user.equals(order.assigneeId()) || (!user.equals(order.reporterId())
                        && !actor.permissions().contains(WorkOrderActor.READ_ALL)))
                    throw new BusinessException(CommonErrorCode.FORBIDDEN);
                if (order.status()!=PENDING_ACCEPTANCE) throw conflict();
                if ("ACCEPT".equals(body.decision())) {
                    transition(order,ACCEPTED,user,"ACCEPTED",body.reason(),null,null);
                    db.update("UPDATE work_order SET shelf_action='RESTORE',shelf_retry_at=UTC_TIMESTAMP(3) WHERE id=?",id);
                } else if ("REJECT".equals(body.decision())) {
                    transition(order,IN_PROGRESS,user,"REJECTED",required(body.reason()),null,null);
                } else throw new BusinessException(CommonErrorCode.BAD_REQUEST);
            }
            case "evaluation" -> {
                actor.require("maintenance:evaluate");
                if (!user.equals(order.reporterId())) throw new BusinessException(CommonErrorCode.FORBIDDEN);
                if (order.status()!=ACCEPTED) throw conflict();
                if (body.rating()==null || body.rating()<1 || body.rating()>5)
                    throw new BusinessException(CommonErrorCode.BAD_REQUEST);
                transition(order,ACCEPTED,user,"EVALUATED",body.comment(),body.rating(),body.comment());
            }
            default -> throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        }
    }

    private void transition(WorkOrder o,WorkOrderStatus next,String user,String action,String text,Integer rating,String comment) {
        if (db.update("""
                UPDATE work_order SET status=?,version=version+1,rating=?,comment=?
                WHERE id=? AND version=? AND rating IS NULL
                """,next.name(),rating,comment,o.id(),o.version())!=1) throw conflict();
        history(o.id(),action,user,o.status().name(),next.name(),text,o.version()+1);
        String recipient = next==PENDING_ACCEPTANCE ? o.reporterId() : o.assigneeId();
        mail.enqueue("m3","work-"+o.id()+"-"+(o.version()+1),recipient,"工单进度更新",
                o.roomName()+" 工单 #"+o.id()+" "+action);
    }

    private void history(long id,String action,String user,String before,String after,String text,long version) {
        db.update("""
            INSERT INTO work_order_history(work_order_id,action,operator_id,from_status,to_status,reason,resulting_version,occurred_at)
            VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(3))
            """,id,action,user,before,after,text,version);
    }

    private String required(String value) {
        if (value==null || value.isBlank()) throw new BusinessException(CommonErrorCode.BAD_REQUEST,"请填写处理说明");
        return value.strip();
    }

    private BusinessException conflict() { return new BusinessException(CommonErrorCode.CONFLICT,"请刷新工单后重试"); }

    @Scheduled(fixedDelay=10000)
    public void retry() {
        for (long id : db.queryForList("""
                SELECT id FROM work_order WHERE shelf_action IS NOT NULL AND shelf_retry_at<=UTC_TIMESTAMP(3)
                ORDER BY shelf_retry_at LIMIT 20
                """,Long.class)) {
            try { sync(id); }
            catch (BusinessException | RestClientException ignored) { /* 下次扫描重试仍在队列中的命令 */ }
        }
    }

    public void sync(long id) {
        if (db.update("""
                UPDATE work_order SET shelf_retry_at=UTC_TIMESTAMP(3)+INTERVAL 30 SECOND
                WHERE id=? AND shelf_action IS NOT NULL AND shelf_retry_at<=UTC_TIMESTAMP(3)
                """,id)!=1) return;
        var row = db.queryForMap("SELECT room_id,shelf_action,assignee_id,version FROM work_order WHERE id=?",id);
        String action = row.get("shelf_action").toString();
        boolean start = "OFF_SHELF".equals(action);
        var request = new SeatOffShelfRequest(((Number)row.get("room_id")).longValue(),Long.toString(id),
                SeatOffShelfRequest.OffShelfAction.valueOf(action));
        try {
            var response = http.call("m1",HttpMethod.POST,"/integration/rooms/off-shelf",request);
            if (!Set.of("APPLIED","ALREADY_APPLIED").contains(response.asText())) throw new RestClientException("下架响应异常");
        } catch (HttpClientErrorException.Conflict conflict) {
            if (!start) throw conflict;
            db.update("UPDATE work_order SET shelf_action=NULL WHERE id=? AND shelf_action='OFF_SHELF'",id);
            throw new BusinessException(CommonErrorCode.CONFLICT,"教室已有占用，协调后重新开工");
        }
        tx.executeWithoutResult(status -> {
            if (db.update("UPDATE work_order SET shelf_action=NULL WHERE id=? AND shelf_action=?",id,action)!=1) return;
            if (start) {
                db.update("UPDATE work_order SET status='IN_PROGRESS',version=version+1 WHERE id=?",id);
                history(id,"STARTED",row.get("assignee_id").toString(),"ASSIGNED","IN_PROGRESS",null,
                        ((Number)row.get("version")).longValue()+1);
            }
        });
    }

    @Scheduled(fixedDelay=30000)
    @Transactional
    public void escalate() {
        var late = db.queryForList("""
            SELECT id,status,assignee_id,version FROM work_order WHERE status IN ('ASSIGNED','IN_PROGRESS')
            AND deadline_at<=UTC_TIMESTAMP(3) AND escalated_at IS NULL LIMIT 100 FOR UPDATE SKIP LOCKED
            """);
        for (var row : late) {
            long id = ((Number)row.get("id")).longValue();
            String state = row.get("status").toString();
            db.update("UPDATE work_order SET escalated_at=UTC_TIMESTAMP(3) WHERE id=?",id);
            history(id,"ESCALATED","SYSTEM",state,state,null,((Number)row.get("version")).longValue());
            var recipients = db.queryForList("""
                SELECT operator_id FROM work_order_history WHERE work_order_id=? AND action IN ('ASSIGNED','REASSIGNED')
                ORDER BY id DESC LIMIT 1
                """,String.class,id);
            recipients.add(row.get("assignee_id").toString());
            for (String user : recipients)
                mail.enqueue("m3","late-"+id,user,"维修超时升级","工单 #"+id+" 已超时，请尽快处理。");
        }
    }
}
