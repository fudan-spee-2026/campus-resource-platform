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
 * BLOCK 时点座位明细快照（表 room_block_seat_snapshot，V4）。
 * 仅审计/对账，不参与冲突裁决（A03：权威在教室级事实表）。
 */
@TableName("room_block_seat_snapshot")
public class RoomBlockSeatSnapshot {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String refId;
    private Long roomId;
    private LocalDate date;
    private Integer hourSlot;
    private Long seatId;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getRefId() { return refId; }
    public void setRefId(String refId) { this.refId = refId; }
    public Long getRoomId() { return roomId; }
    public void setRoomId(Long roomId) { this.roomId = roomId; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public Integer getHourSlot() { return hourSlot; }
    public void setHourSlot(Integer hourSlot) { this.hourSlot = hourSlot; }
    public Long getSeatId() { return seatId; }
    public void setSeatId(Long seatId) { this.seatId = seatId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
