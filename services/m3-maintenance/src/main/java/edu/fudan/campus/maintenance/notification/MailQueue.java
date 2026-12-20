package edu.fudan.campus.maintenance.notification;

import edu.fudan.campus.common.response.ApiResponse;
import edu.fudan.campus.common.security.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
public class MailQueue {
    private final JdbcTemplate db;
    private final CampusHttp http;
    private final MailSender mail;
    private final String from;

    public MailQueue(JdbcTemplate db, CampusHttp http, MailSender mail,
                     @Value("${MAIL_FROM:campus@localhost}") String from) {
        this.db = db;
        this.http = http;
        this.mail = mail;
        this.from = from;
    }

    record Notice(@NotBlank @Size(max=128) String eventId, @NotNull @Pattern(regexp="[1-9][0-9]{0,18}") String recipientId,
                  @NotBlank @Size(max=128) @Pattern(regexp="[^\\r\\n]+") String subject, @NotBlank @Size(max=2000) String body) {}

    @PostMapping("/internal/notifications")
    public ApiResponse<String> receive(@Valid @RequestBody Notice n) {
        enqueue(Actor.current().id(), n.eventId(), n.recipientId(), n.subject(), n.body());
        return ApiResponse.ok("QUEUED");
    }

    public void enqueue(String source,String id,String recipient,String subject,String body) {
        db.update("""
                INSERT INTO campus_mail(source,event_id,recipient_id,subject,body,retry_at)
                VALUES(?,?,?,?,?,UTC_TIMESTAMP()) ON DUPLICATE KEY UPDATE id=id
                """,source,id,recipient,subject,body);
    }

    @Scheduled(fixedDelay=5000)
    @Transactional
    public void assignments() {
        for (var row : db.queryForList("SELECT * FROM notification_intent WHERE queued=false LIMIT 50 FOR UPDATE SKIP LOCKED")) {
            String body = "工单 #" + row.get("work_order_id") + " 派单信息已变更，请查看工单详情。";
            enqueue("m3","assign-"+row.get("id"),row.get("assignee_id").toString(),"维修派单",body);
            if (row.get("previous_assignee_id") != null)
                enqueue("m3","assign-"+row.get("id"),row.get("previous_assignee_id").toString(),"工单已改派",body);
            db.update("UPDATE notification_intent SET queued=true WHERE id=?",row.get("id"));
        }
    }

    @Scheduled(fixedDelay=10000)
    public void send() {
        var rows = db.queryForList("""
                SELECT * FROM campus_mail WHERE sent_at IS NULL AND retry_at<=UTC_TIMESTAMP() ORDER BY retry_at LIMIT 25
                """);
        for (var row : rows) {
            Object id = row.get("id");
            if (db.update("""
                    UPDATE campus_mail SET retry_at=UTC_TIMESTAMP()+INTERVAL 2 MINUTE, attempts=attempts+1
                    WHERE id=? AND sent_at IS NULL AND retry_at<=UTC_TIMESTAMP()
                    """,id)!=1) continue;
            try {
                String email = http.call("m2",HttpMethod.GET,"/internal/users/"+row.get("recipient_id")+"/email",null).asText();
                if (email.isBlank()) throw new IllegalStateException("缺少收件地址");
                var msg = new SimpleMailMessage();
                msg.setFrom(from);
                msg.setTo(email);
                msg.setSubject(row.get("subject").toString());
                msg.setText(row.get("body").toString());
                mail.send(msg);
                db.update("UPDATE campus_mail SET sent_at=UTC_TIMESTAMP() WHERE id=?",id);
            } catch (RuntimeException failure) {
                db.update("""
                    UPDATE campus_mail SET retry_at=TIMESTAMPADD(SECOND,LEAST(3600,10*POW(2,LEAST(attempts,9))),UTC_TIMESTAMP())
                    WHERE id=? AND sent_at IS NULL
                    """,id);
            }
        }
    }
}
