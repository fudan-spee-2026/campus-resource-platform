package edu.fudan.campus.reservation.entity;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 座位小时格占用（表 seat_occupation，V3）。
 *
 * <p>每个日期、小时分别按座位和用户唯一，避免一个座位被多人预约或一个人占多个座位。
 * 整教室占用的权威在教室级 room_allocation_fact（A03），本表只写 source=SELF。
 */
@TableName("seat_occupation")
public class SeatOccupation {

    public static final String SOURCE_SELF = "SELF";
    public static final String SOURCE_M2_APPROVAL = "M2_APPROVAL"; // 预留
    public static final String SOURCE_M3_REPAIR = "M3_REPAIR";     // 预留

    @TableId(type = IdType.AUTO)
    private Long id;
    private String userId;
    private Long seatId;
    private Long roomId;
    private LocalDate date;
    private Integer hourSlot;
    private String source;
    private Long bookingId;
    private String refId;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public Long getSeatId() { return seatId; }
    public void setSeatId(Long seatId) { this.seatId = seatId; }
    public Long getRoomId() { return roomId; }
    public void setRoomId(Long roomId) { this.roomId = roomId; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public Integer getHourSlot() { return hourSlot; }
    public void setHourSlot(Integer hourSlot) { this.hourSlot = hourSlot; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public Long getBookingId() { return bookingId; }
    public void setBookingId(Long bookingId) { this.bookingId = bookingId; }
    public String getRefId() { return refId; }
    public void setRefId(String refId) { this.refId = refId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
