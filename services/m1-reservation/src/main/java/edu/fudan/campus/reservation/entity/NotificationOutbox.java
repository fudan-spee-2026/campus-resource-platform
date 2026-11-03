package edu.fudan.campus.reservation.entity;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 通知发件箱，表 notification_outbox（V3）。
 *
 * <p>TODO(B01)：投递目标为 M3 通知接口，契约待 M3 组定义（docs/api/README.md 占位）；
 * 投递调度（扫 PENDING/FAILED 到期行 → 调 M3 → 指数退避）随 V5 实现。
 * UNIQUE(notify_type, booking_id) 保证重发不产生重复提醒。
 */
@TableName("notification_outbox")
public class NotificationOutbox {

    public static final String TYPE_REMIND_BEFORE_START = "REMIND_BEFORE_START";
    public static final String TYPE_REMIND_AFTER_START = "REMIND_AFTER_START";
    public static final String TYPE_NOSHOW_CANCELLED = "NOSHOW_CANCELLED";
    public static final String TYPE_REPAIR_CANCELLED = "ROOM_REPAIR_CANCELLED";
    public static final String TYPE_ROOM_DISABLED_CANCELLED = "ROOM_DISABLED_CANCELLED";

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_SENT = 1;
    public static final int STATUS_FAILED = 2;

    @TableId(type = IdType.AUTO)
    private Long id;
    private String notifyType;
    private Long bookingId;
    private String recipientUserId;
    /** JSON 文本（MySQL JSON 列），TODO(B01) 按 M3 契约冻结结构 */
    private String payload;
    private Integer status;
    private Integer retryCount;
    private LocalDateTime nextRetryAt;
    private LocalDateTime createdAt;
    private LocalDateTime sentAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getNotifyType() { return notifyType; }
    public void setNotifyType(String notifyType) { this.notifyType = notifyType; }
    public Long getBookingId() { return bookingId; }
    public void setBookingId(Long bookingId) { this.bookingId = bookingId; }
    public String getRecipientUserId() { return recipientUserId; }
    public void setRecipientUserId(String recipientUserId) { this.recipientUserId = recipientUserId; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Integer getRetryCount() { return retryCount; }
    public void setRetryCount(Integer retryCount) { this.retryCount = retryCount; }
    public LocalDateTime getNextRetryAt() { return nextRetryAt; }
    public void setNextRetryAt(LocalDateTime nextRetryAt) { this.nextRetryAt = nextRetryAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getSentAt() { return sentAt; }
    public void setSentAt(LocalDateTime sentAt) { this.sentAt = sentAt; }
}
