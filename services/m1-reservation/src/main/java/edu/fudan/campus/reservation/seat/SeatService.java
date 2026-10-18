package edu.fudan.campus.reservation.seat;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.reservation.room.RoomService;
import edu.fudan.campus.reservation.seat.dto.SeatResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 座位管理（RD-02）与座位查询（R1-01 的筛选部分；时段可用性随 booking 实现接入）。
 */
@Service
public class SeatService {

    private final SeatMapper seatMapper;
    private final RoomService roomService;

    public SeatService(SeatMapper seatMapper, RoomService roomService) {
        this.seatMapper = seatMapper;
        this.roomService = roomService;
    }

    /**
     * 教室内启用座位列表。
     *
     * @param hasPower null=全部；true=仅有插座；false=仅无插座
     */
    public List<SeatResponse> listSeats(Long roomId, Boolean hasPower) {
        roomService.requireEnabledRoom(roomId);
        return seatMapper.selectList(new LambdaQueryWrapper<Seat>()
                        .eq(Seat::getRoomId, roomId)
                        .eq(Seat::getStatus, Seat.STATUS_ENABLED)
                        .eq(hasPower != null, Seat::getHasPower, hasPower)
                        .orderByAsc(Seat::getSeatNo))
                .stream().map(SeatResponse::from).toList();
    }
}
