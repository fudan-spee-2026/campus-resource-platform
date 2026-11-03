package edu.fudan.campus.reservation.seat;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import edu.fudan.campus.reservation.booking.ReservationService;
import edu.fudan.campus.reservation.room.RoomService;
import edu.fudan.campus.reservation.seat.dto.SeatItem;
import edu.fudan.campus.reservation.seat.dto.SeatResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 座位管理（RD-02）与座位查询（R1-01 的筛选部分；时段可用性见 SeatController 查询参数）。
 */
@Service
public class SeatService {

    private final SeatMapper seatMapper;
    private final RoomService roomService;
    private final ReservationService reservationService;

    public SeatService(SeatMapper seatMapper, RoomService roomService,
                       ReservationService reservationService) {
        this.seatMapper = seatMapper;
        this.roomService = roomService;
        this.reservationService = reservationService;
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

    /** 批量登记座位（RD-02）；重复编号跳过。TODO(C07)：接入 JWT 后限 seat:manage。 */
    @Transactional
    public List<Seat> batchCreate(Long roomId, List<SeatItem> items) {
        roomService.requireRoom(roomId);
        return items.stream().map(item -> {
            Long exists = seatMapper.selectCount(new LambdaQueryWrapper<Seat>()
                    .eq(Seat::getRoomId, roomId)
                    .eq(Seat::getSeatNo, item.seatNo()));
            if (exists > 0) {
                return null; // 幂等：重复编号跳过
            }
            Seat seat = new Seat();
            seat.setRoomId(roomId);
            seat.setSeatNo(item.seatNo());
            seat.setHasPower(Boolean.TRUE.equals(item.hasPower()));
            seat.setStatus(Seat.STATUS_ENABLED);
            seatMapper.insert(seat);
            return seat;
        }).filter(Objects::nonNull).toList();
    }

    /** 座位维护（插座标记/停启用）；停用时清退未来预约（RD-02）。TODO(C07)：权限。 */
    @Transactional
    public Seat update(Long seatId, Boolean hasPower, Integer status) {
        Seat seat = seatMapper.selectById(seatId);
        if (seat == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "座位不存在：" + seatId);
        }
        if (hasPower != null) {
            seat.setHasPower(hasPower);
        }
        if (status != null) {
            seat.setStatus(status);
        }
        seatMapper.updateById(seat);
        if (status != null && status == Seat.STATUS_DISABLED) {
            reservationService.cancelFutureBySeat(seatId,
                    edu.fudan.campus.reservation.booking.Booking.CANCEL_SEAT_DISABLED,
                    edu.fudan.campus.reservation.booking.NotificationOutbox.TYPE_ROOM_DISABLED_CANCELLED);
        }
        return seat;
    }
}
