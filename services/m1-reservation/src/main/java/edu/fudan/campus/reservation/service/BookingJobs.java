package edu.fudan.campus.reservation.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.common.security.CampusHttp;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.Map;
import static edu.fudan.campus.reservation.entity.NotificationOutbox.*;

@Service
public class BookingJobs {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final ConfigService config;
    private final BookingMapper bookings;
    private final ReservationService reservations;
    private final NotificationOutboxService events;
    private final CampusHttp http;
    private final ObjectMapper json;

    public BookingJobs(JdbcTemplate db, ConfigService config, BookingMapper bookings, ReservationService reservations,
                       NotificationOutboxService events, CampusHttp http, ObjectMapper json) {
        this.db = db;
        this.config = config;
        this.bookings = bookings;
        this.reservations = reservations;
        this.events = events;
        this.http = http;
        this.json = json;
    }

    @Scheduled(fixedDelay = 30000)
    @Transactional
    public void scan() { scanAt(LocalDateTime.now(ZONE)); }

    @Transactional
    public void scanAt(LocalDateTime now) {
        int before = config.getInt(SystemConfig.KEY_REMIND_BEFORE, 15);
        int after = config.getInt(SystemConfig.KEY_REMIND_AFTER, 10);
        int timeout = config.getInt(SystemConfig.KEY_NOSHOW_CANCEL, 15);
        db.update("UPDATE booking SET status=2 WHERE status=1 AND TIMESTAMPADD(HOUR,end_hour,date)<=?", now);
        var due = bookings.selectList(new LambdaQueryWrapper<Booking>()
                .eq(Booking::getStatus, Booking.STATUS_PENDING_SIGNIN)
                .le(Booking::getDate, now.plusMinutes(before).toLocalDate())
                .apply("TIMESTAMPADD(HOUR,start_hour,date)<={0}", now.plusMinutes(before))
                .last("FOR UPDATE SKIP LOCKED"));
        for (Booking b : due) {
            LocalDateTime start = b.getDate().atTime(b.getStartHour(), 0);
            String type;
            if (!now.isBefore(start.plusMinutes(timeout))) {
                reservations.cancel(b, Booking.CANCEL_NOSHOW);
                db.update("INSERT INTO violation(user_id,booking_id,occurred_date) VALUES(?,?,?)",
                        b.getUserId(), b.getId(), b.getDate());
                type = TYPE_NOSHOW_CANCELLED;
            } else if (!now.isBefore(start.plusMinutes(after))) type = TYPE_REMIND_AFTER_START;
            else if (now.isBefore(start)) type = TYPE_REMIND_BEFORE_START;
            else continue;
            if (db.queryForObject("SELECT COUNT(*) FROM notification_outbox WHERE booking_id=? AND notify_type=?",
                    Integer.class, b.getId(), type) == 0) {
                events.enqueue(type, b, db.queryForObject("SELECT name FROM room WHERE id=?", String.class, b.getRoomId()),
                        db.queryForObject("SELECT seat_no FROM seat WHERE id=?", String.class, b.getSeatId()));
            }
        }
    }

    @Scheduled(fixedDelay = 10000)
    public void deliver() {
        var rows = db.queryForList("""
            SELECT * FROM notification_outbox WHERE status IN (0,2) AND next_retry_at<=? ORDER BY next_retry_at LIMIT 30
            """, LocalDateTime.now(ZONE));
        for (var row : rows) {
            var id = row.get("id");
            try {
                var data = json.readTree(row.get("payload").toString());
                String subject = switch (data.path("notifyType").asText()) {
                    case TYPE_REMIND_BEFORE_START -> "预约即将开始";
                    case TYPE_REMIND_AFTER_START -> "请尽快签到";
                    case TYPE_NOSHOW_CANCELLED -> "未签到，已取消预约并记录违约";
                    case TYPE_REPAIR_CANCELLED -> "教室维修，预约已取消";
                    default -> "资源停用，预约已取消";
                };
                String body = "%s %s 座位 %s，%s:00 至 %s:00".formatted(data.path("date").asText(),
                        data.path("roomName").asText(), data.path("seatNo").asText(),
                        data.path("startHour").asText(), data.path("endHour").asText());
                http.call("m3", HttpMethod.POST, "/internal/notifications", Map.of("eventId", "booking-" + id,
                        "recipientId", row.get("recipient_user_id"), "subject", subject, "body", body));
                db.update("UPDATE notification_outbox SET status=1,sent_at=? WHERE id=?", LocalDateTime.now(ZONE), id);
            } catch (Exception failure) {
                db.update("""
                    UPDATE notification_outbox SET status=2,next_retry_at=TIMESTAMPADD(SECOND,LEAST(3600,10*POW(2,LEAST(retry_count,9))),?),
                    retry_count=retry_count+1 WHERE id=? AND status<>1
                    """, LocalDateTime.now(ZONE), id);
            }
        }
    }
}
