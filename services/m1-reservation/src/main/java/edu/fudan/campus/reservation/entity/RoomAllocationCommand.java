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
 * 占用命令流水（表 room_allocation_command，V4）。refId 唯一 → 幂等去重；
 * result=REJECTED 时记录 error_code（A08），重复请求返回首次结果。
 */
@TableName("room_allocation_command")
public class RoomAllocationCommand {

    public static final String RESULT_APPLIED = "APPLIED";
    public static final String RESULT_ALREADY_APPLIED = "ALREADY_APPLIED";
    public static final String RESULT_STALE = "STALE";
    public static final String RESULT_REJECTED = "REJECTED";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String refId;
    private String allocationRef;
    private Long roomId;
    private LocalDate date;
    /** JSON 文本：hourSlots 数组 */
    private String hourSlots;
    private String action;
    /** JSON 文本：原始请求快照（幂等载荷比对的依据） */
    private String payload;
    private String result;
    private Integer errorCode;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getRefId() { return refId; }
    public void setRefId(String refId) { this.refId = refId; }
    public String getAllocationRef() { return allocationRef; }
    public void setAllocationRef(String allocationRef) { this.allocationRef = allocationRef; }
    public Long getRoomId() { return roomId; }
    public void setRoomId(Long roomId) { this.roomId = roomId; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate date) { this.date = date; }
    public String getHourSlots() { return hourSlots; }
    public void setHourSlots(String hourSlots) { this.hourSlots = hourSlots; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public Integer getErrorCode() { return errorCode; }
    public void setErrorCode(Integer errorCode) { this.errorCode = errorCode; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
