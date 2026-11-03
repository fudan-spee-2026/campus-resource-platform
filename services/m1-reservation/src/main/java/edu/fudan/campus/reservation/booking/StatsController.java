package edu.fudan.campus.reservation.booking;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.response.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/**
 * 预约与座位利用统计（R1-07，运营管理员）。
 *
 * <p>TODO(C07)：接入 JWT 后限 reservation:read:all / 运营角色。
 * TODO(R1-07 完善)：座位利用率目前给"占用小时格数/启用座位数"的粗粒度比值，
 * 分母含开放小时的精确口径与按日/按房间分组报表随 V7 落地（数据量大时再议物化表）。
 */
@RestController
@RequestMapping("/stats")
public class StatsController {

    private final BookingMapper bookingMapper;
    private final ViolationMapper violationMapper;
    private final SeatOccupationMapper occupationMapper;
    private final edu.fudan.campus.reservation.seat.SeatMapper seatMapper;

    public StatsController(BookingMapper bookingMapper, ViolationMapper violationMapper,
                           SeatOccupationMapper occupationMapper,
                           edu.fudan.campus.reservation.seat.SeatMapper seatMapper) {
        this.bookingMapper = bookingMapper;
        this.violationMapper = violationMapper;
        this.occupationMapper = occupationMapper;
        this.seatMapper = seatMapper;
    }

    /** 预约量/取消/违约统计（按日期区间，可按教室过滤）。 */
    @GetMapping("/bookings")
    public ApiResponse<Map<String, Long>> bookingStats(
            @RequestParam LocalDate dateFrom, @RequestParam LocalDate dateTo,
            @RequestParam(required = false) Long roomId) {
        return ApiResponse.ok(Map.of(
                "total", countBookings(null, dateFrom, dateTo, roomId),
                "pending", countBookings(Booking.STATUS_PENDING_SIGNIN, dateFrom, dateTo, roomId),
                "checkedIn", countBookings(Booking.STATUS_CHECKED_IN, dateFrom, dateTo, roomId),
                "cancelled", countBookings(Booking.STATUS_CANCELLED, dateFrom, dateTo, roomId),
                "violations", violationMapper.selectCount(new LambdaQueryWrapper<Violation>()
                        .between(Violation::getOccurredDate, dateFrom, dateTo))));
    }

    /** 座位利用：区间内个人占用小时格数与启用座位数（粗口径，完善见类注释 TODO）。 */
    @GetMapping("/seats/utilization")
    public ApiResponse<Map<String, Long>> seatUtilization(
            @RequestParam LocalDate dateFrom, @RequestParam LocalDate dateTo,
            @RequestParam(required = false) Long roomId) {
        long occupiedHours = occupationMapper.selectCount(new LambdaQueryWrapper<SeatOccupation>()
                .between(SeatOccupation::getDate, dateFrom, dateTo)
                .eq(roomId != null, SeatOccupation::getRoomId, roomId));
        long activeSeats = seatMapper.selectCount(new LambdaQueryWrapper<edu.fudan.campus.reservation.seat.Seat>()
                .eq(edu.fudan.campus.reservation.seat.Seat::getStatus,
                        edu.fudan.campus.reservation.seat.Seat.STATUS_ENABLED)
                .eq(roomId != null, edu.fudan.campus.reservation.seat.Seat::getRoomId, roomId));
        return ApiResponse.ok(Map.of(
                "occupiedHours", occupiedHours,
                "activeSeats", activeSeats));
    }

    private long countBookings(Integer status, LocalDate from, LocalDate to, Long roomId) {
        return bookingMapper.selectCount(new LambdaQueryWrapper<Booking>()
                .eq(status != null, Booking::getStatus, status)
                .eq(roomId != null, Booking::getRoomId, roomId)
                .between(Booking::getDate, from, to));
    }
}
