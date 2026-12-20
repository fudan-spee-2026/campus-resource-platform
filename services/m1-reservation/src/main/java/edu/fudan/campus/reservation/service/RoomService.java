package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.stereotype.Service;
import edu.fudan.campus.common.space.Space;
import edu.fudan.campus.common.security.Actor;

import java.time.LocalTime;
import java.util.List;

/**
 * 教室管理（RD-01）：登记、查询、维护（停用/开放时间/院系）。
 */
@Service
public class RoomService {

    private final RoomMapper roomMapper;
    private final RoomProjection projection;

    public RoomService(RoomMapper roomMapper, RoomProjection projection) {
        this.roomMapper = roomMapper;
        this.projection = projection;
    }

    public RoomResponse create(RoomCreateRequest request) {
        return RoomResponse.from(projection.save(new Space(null, request.name(), request.building(),
                request.department(), request.openTime(), request.closeTime(), 1, 0)));
    }

    public Room lock(long id) {
        Room room = roomMapper.lock(id);
        if (room == null) throw new BusinessException(CommonErrorCode.NOT_FOUND);
        return room;
    }

    /** 全部启用中的教室列表（供学生端查询）。 */
    public List<RoomResponse> listEnabled(String building,String department) {
        return roomMapper.selectList(new LambdaQueryWrapper<Room>()
                        .eq(building != null && !building.isBlank(), Room::getBuilding, building)
                        .eq(department != null, Room::getDepartment, department)
                        .eq(Room::getStatus, Room.STATUS_ENABLED)
                        .orderByAsc(Room::getName))
                .stream().filter(r -> Actor.current().canBook(r.getDepartment())).map(RoomResponse::from).toList();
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

    /** 管理列表（RD-01）。*/
    public List<Room> listAll(boolean includeDisabled) {
        return roomMapper.selectList(new LambdaQueryWrapper<Room>()
                .eq(!includeDisabled, Room::getStatus, Room.STATUS_ENABLED)
                .orderByAsc(Room::getName));
    }

    public Room update(Long id, String building, String department, LocalTime openTime, LocalTime closeTime, Integer status) {
        Space old = projection.snapshot(requireRoom(id));
        return projection.save(new Space(id, old.name(), building == null ? old.building() : building,
                department == null ? old.department() : department, openTime == null ? old.openTime() : openTime,
                closeTime == null ? old.closeTime() : closeTime, status == null ? old.status() : status, old.version()));
    }
}
