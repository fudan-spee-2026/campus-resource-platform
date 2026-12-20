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
 */
@Service
public class NotificationOutboxService {

    private final NotificationOutboxMapper outboxMapper;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule());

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
        row.setNextRetryAt(LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")));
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
