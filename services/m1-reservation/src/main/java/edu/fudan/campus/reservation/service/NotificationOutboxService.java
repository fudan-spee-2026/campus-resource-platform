package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 提醒/取消通知入队（表 notification_outbox）。
 *
 * <p>UNIQUE(notify_type, booking_id) 幂等：同一事件重复入队直接忽略，重试安全。
 * TODO(B01)：投递调度（扫 PENDING → 调 M3 通知接口 → 指数退避）待 M3 契约落定后实现（V5）；
 * TODO(C11)：出站服务身份（服务 token）待三组 ADR 二选一后接入。
 */
@Service
public class NotificationOutboxService {

    private final NotificationOutboxMapper outboxMapper;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule()); // TODO(B01): payload 结构随 M3 契约冻结

    public NotificationOutboxService(NotificationOutboxMapper outboxMapper) {
        this.outboxMapper = outboxMapper;
    }

    public void enqueue(String notifyType, Booking booking, String roomName, String seatNo) {
        NotificationOutbox row = new NotificationOutbox();
        row.setNotifyType(notifyType);
        row.setBookingId(booking.getId());
        row.setRecipientUserId(booking.getUserId());
        row.setPayload(toJson(Map.of(
                "notifyType", notifyType,
                "userId", booking.getUserId(),
                "roomId", booking.getRoomId(),
                "roomName", roomName == null ? "" : roomName,
                "seatNo", seatNo == null ? "" : seatNo,
                "date", booking.getDate().toString(),
                "startHour", booking.getStartHour(),
                "endHour", booking.getEndHour())));
        row.setStatus(NotificationOutbox.STATUS_PENDING);
        row.setRetryCount(0);
        row.setNextRetryAt(LocalDateTime.now());
        try {
            outboxMapper.insert(row);
        } catch (DuplicateKeyException ignored) {
            // 同一事件已入队，幂等忽略
        }
    }

    private String toJson(Map<String, ?> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }
}
