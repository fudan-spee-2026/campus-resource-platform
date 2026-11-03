package edu.fudan.campus.reservation.room;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import edu.fudan.campus.reservation.booking.ReservationService;
import edu.fudan.campus.reservation.room.dto.RoomCreateRequest;
import edu.fudan.campus.reservation.room.dto.RoomResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.util.List;

/**
 * 教室管理（RD-01）：登记、查询、维护（停用/开放时间/院系）。
 */
@Service
public class RoomService {

    private final RoomMapper roomMapper;
    private final ReservationService reservationService;

    public RoomService(RoomMapper roomMapper, ReservationService reservationService) {
        this.roomMapper = roomMapper;
        this.reservationService = reservationService;
    }

    public RoomResponse create(RoomCreateRequest request) {
        String name = request.name().trim();
        Long duplicate = roomMapper.selectCount(
                new LambdaQueryWrapper<Room>().eq(Room::getName, name));
        if (duplicate > 0) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "教室已存在：" + name);
        }
        Room room = new Room();
        room.setName(name);
        room.setBuilding(request.building().trim());
        room.setDepartment(request.department() == null ? "" : request.department().trim());
        room.setOpenTime(request.openTime());
        room.setCloseTime(request.closeTime());
        room.setStatus(Room.STATUS_ENABLED);
        roomMapper.insert(room);
        return RoomResponse.from(room);
    }

    /** 全部启用中的教室列表（供学生端查询）。 */
    public List<RoomResponse> listEnabled() {
        return roomMapper.selectList(new LambdaQueryWrapper<Room>()
                        .eq(Room::getStatus, Room.STATUS_ENABLED)
                        .orderByAsc(Room::getName))
                .stream().map(RoomResponse::from).toList();
    }

    public Room requireEnabledRoom(Long roomId) {
        Room room = roomMapper.selectById(roomId);
        if (room == null || room.getStatus() != Room.STATUS_ENABLED) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "教室不存在或未开放：" + roomId);
        }
        return room;
    }

    /** 管理侧：任意状态教室（存在即返回，含停用——A01：由调用方判断状态）。 */
    public Room requireRoom(Long roomId) {
        Room room = roomMapper.selectById(roomId);
        if (room == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "教室不存在：" + roomId);
        }
        return room;
    }

    /** 管理列表（RD-01）。TODO(C07)：接入 JWT 后限 room:manage。 */
    public List<Room> listAll(boolean includeDisabled) {
        return roomMapper.selectList(new LambdaQueryWrapper<Room>()
                .eq(!includeDisabled, Room::getStatus, Room.STATUS_ENABLED)
                .orderByAsc(Room::getName));
    }

    /**
     * 教室信息维护（开放时间/院系/停启用，RD-01）。
     * 停用时清退未来预约（cancel_reason=ROOM_DISABLED）。
     * TODO(C07)：权限；TODO(C08)：department 字段将迁移为 departmentCode。
     */
    @Transactional
    public Room update(Long roomId, String building, String department,
                       LocalTime openTime, LocalTime closeTime, Integer status) {
        Room room = requireRoom(roomId);
        if (building != null) {
            room.setBuilding(building);
        }
        if (department != null) {
            room.setDepartment(department);
        }
        if (openTime != null) {
            room.setOpenTime(openTime);
        }
        if (closeTime != null) {
            room.setCloseTime(closeTime);
        }
        if (status != null) {
            room.setStatus(status);
        }
        roomMapper.updateById(room);
        if (status != null && status == Room.STATUS_DISABLED) {
            reservationService.cancelFutureByRoom(roomId,
                    edu.fudan.campus.reservation.booking.Booking.CANCEL_ROOM_DISABLED,
                    edu.fudan.campus.reservation.booking.NotificationOutbox.TYPE_ROOM_DISABLED_CANCELLED);
        }
        return room;
    }
}
