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
 * 教室级占用事实（表 room_allocation_fact，V4）——整教室占用的权威记录。
 *
 * <p>粒度 = 教室×日期×小时段；冲突裁决只看本表（A03）。
 * state=RELEASED 即 tombstone，防止迟到 BLOCK 复活（A06）。
 */
@TableName("room_allocation_fact")
public class RoomAllocationFact {

    public static final String STATE_BLOCKED = "BLOCKED";
    public static final String STATE_RELEASED = "RELEASED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String allocationRef;
    private Long roomId;
    private LocalDate date;
    private Integer hourSlot;
    private String state;
    private Integer version;
    @com.baomidou.mybatisplus.annotation.TableField(updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getAllocationRef() { return allocationRef; }
    public void setAllocationRef(String allocationRef) { this.allocationRef = allocationRef; }
    public Long getRoomId() { return roomId; }
    public void setRoomId(Long roomId) { this.roomId = roomId; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public Integer getHourSlot() { return hourSlot; }
    public void setHourSlot(Integer hourSlot) { this.hourSlot = hourSlot; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
