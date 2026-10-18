package edu.fudan.campus.reservation.room;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import edu.fudan.campus.reservation.room.dto.RoomCreateRequest;
import edu.fudan.campus.reservation.room.dto.RoomResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 教室管理（RD-01）：登记与查询；停用/开放时间维护后续迭代补充。
 */
@Service
public class RoomService {

    private final RoomMapper roomMapper;

    public RoomService(RoomMapper roomMapper) {
        this.roomMapper = roomMapper;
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
}
