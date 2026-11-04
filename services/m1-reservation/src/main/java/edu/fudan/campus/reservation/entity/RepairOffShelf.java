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
 * M3 维修下架状态（表 repair_off_shelf，V4）。房间级；work_order_id 幂等（RX-02）。
 *
 * <p>TODO(A05)：维修遇已确认占用的覆盖政策待 M3 回复——首版=返回冲突、不自动取消。
 */
@TableName("repair_off_shelf")
public class RepairOffShelf {

    public static final int STATE_OFF_SHELF = 0;
    public static final int STATE_RESTORED = 1;

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long roomId;
    private String workOrderId;
    private Integer state;
    private LocalDateTime createdAt;
    @com.baomidou.mybatisplus.annotation.TableField(updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getRoomId() { return roomId; }
    public void setRoomId(Long roomId) { this.roomId = roomId; }
    public String getWorkOrderId() { return workOrderId; }
    public void setWorkOrderId(String workOrderId) { this.workOrderId = workOrderId; }
    public Integer getState() { return state; }
    public void setState(Integer state) { this.state = state; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
