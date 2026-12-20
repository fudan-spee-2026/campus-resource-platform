package edu.fudan.campus.reservation.controller;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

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
 */
@RestController
@RequestMapping("/stats")
public class StatsController {

    private final RoomService rooms;
    private final BookingMapper bookingMapper;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    public StatsController(BookingMapper bookingMapper, org.springframework.jdbc.core.JdbcTemplate db, RoomService rooms) {
        this.rooms = rooms;
        this.bookingMapper = bookingMapper;
        this.db = db;
    }

    @GetMapping("/rooms")
    public ApiResponse<java.util.List<RoomResponse>> rooms() {
        return ApiResponse.ok(rooms.listAll(true).stream().map(RoomResponse::from).toList());
    }

    /** 预约量/取消/违约统计（按日期区间，可按教室过滤）。 */
    @GetMapping("/bookings")
    public ApiResponse<Map<String, Long>> bookingStats(
            @RequestParam LocalDate dateFrom, @RequestParam LocalDate dateTo,
            @RequestParam(required = false) Long roomId) {
        validate(dateFrom, dateTo);
        return ApiResponse.ok(Map.of(
                "completed", countBookings(Booking.STATUS_COMPLETED, dateFrom, dateTo, roomId),
                "total", countBookings(null, dateFrom, dateTo, roomId),
                "pending", countBookings(Booking.STATUS_PENDING_SIGNIN, dateFrom, dateTo, roomId),
                "checkedIn", countBookings(Booking.STATUS_CHECKED_IN, dateFrom, dateTo, roomId),
                "cancelled", countBookings(Booking.STATUS_CANCELLED, dateFrom, dateTo, roomId),
                "violations", db.queryForObject("""
                    SELECT COUNT(*) FROM violation v JOIN booking b ON b.id=v.booking_id
                    WHERE v.occurred_date BETWEEN ? AND ? AND (? IS NULL OR b.room_id=?)
                    """, Long.class, dateFrom, dateTo, roomId, roomId)));
    }

    /** 座位利用：区间内个人占用小时格数与启用座位数（以当前启用座位及开放时间为基准）。 */
    @GetMapping("/seats/utilization")
    public ApiResponse<Map<String, Number>> seatUtilization(
            @RequestParam LocalDate dateFrom, @RequestParam LocalDate dateTo,
            @RequestParam(required = false) Long roomId) {
        validate(dateFrom, dateTo);
        var totals = db.queryForMap("""
                SELECT COUNT(*) AS active,
                    COALESCE(SUM(IF(HOUR(r.close_time)=0,24,HOUR(r.close_time))-HOUR(r.open_time)),0) AS hours_per_day
                FROM seat s JOIN room r ON r.id=s.room_id WHERE s.status=1 AND r.status=1 AND (? IS NULL OR r.id=?)
                """,roomId,roomId);
        long capacity = ((Number)totals.get("hours_per_day")).longValue()
                * (java.time.temporal.ChronoUnit.DAYS.between(dateFrom,dateTo)+1);
        long occupiedHours = db.queryForObject("""
                SELECT COUNT(*) FROM seat_occupation o JOIN seat s ON s.id=o.seat_id JOIN room r ON r.id=s.room_id
                WHERE s.status=1 AND r.status=1 AND o.date BETWEEN ? AND ? AND (? IS NULL OR r.id=?)
                AND o.hour_slot>=HOUR(r.open_time) AND o.hour_slot<IF(HOUR(r.close_time)=0,24,HOUR(r.close_time))
                """,Long.class,dateFrom,dateTo,roomId,roomId);
        long activeSeats = ((Number)totals.get("active")).longValue();
        return ApiResponse.ok(Map.of(
                "capacityHours", capacity, "utilization", capacity == 0 ? 0 : (double)occupiedHours / capacity,
                "occupiedHours", occupiedHours,
                "activeSeats", activeSeats));
    }

    private void validate(LocalDate start, LocalDate end) {
        if (end.isBefore(start)) throw new edu.fudan.campus.common.exception.BusinessException(
                edu.fudan.campus.common.exception.CommonErrorCode.BAD_REQUEST);
    }

    private long countBookings(Integer status, LocalDate from, LocalDate to, Long roomId) {
        return bookingMapper.selectCount(new LambdaQueryWrapper<Booking>()
                .eq(status != null, Booking::getStatus, status)
                .eq(roomId != null, Booking::getRoomId, roomId)
                .between(Booking::getDate, from, to));
    }
}
