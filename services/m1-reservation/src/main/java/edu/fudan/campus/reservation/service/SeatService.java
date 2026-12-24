package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.dto.SeatResponse.UnavailableReason;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 座位管理（RD-02）与座位查询（R1-01 的筛选部分；时段可用性见 SeatController 查询参数）。
 */
@Service
public class SeatService {

    private final org.springframework.jdbc.core.JdbcTemplate db;
    private final SeatMapper seatMapper;
    private final RoomService roomService;
    private final ReservationService reservationService;

    public SeatService(SeatMapper seatMapper, RoomService roomService,
                       ReservationService reservationService, org.springframework.jdbc.core.JdbcTemplate db) {
        this.db = db;
        this.seatMapper = seatMapper;
        this.roomService = roomService;
        this.reservationService = reservationService;
    }

    /**
     * 教室内启用座位列表。
     *
     * @param hasPower null=全部；true=仅有插座；false=仅无插座
     */
    public List<SeatResponse> listSeats(Long roomId, Boolean hasPower, LocalDate date,
                                         Integer startHour, Integer endHour, boolean includeUnavailable) {
        Room room = roomService.requireEnabledRoom(roomId);
        var actor = edu.fudan.campus.common.security.Actor.current();
        if (!actor.canBook(room.getDepartment()) && !actor.has("seat:manage"))
            throw new BusinessException(CommonErrorCode.FORBIDDEN);
        boolean timed = date != null || startHour != null || endHour != null;
        if (timed || includeUnavailable) {
            if (date == null || startHour == null || endHour == null)
                throw new BusinessException(CommonErrorCode.BAD_REQUEST);
            reservationService.validateHours(room, date, startHour, endHour);
        }

        UnavailableReason roomReason = roomRestriction(roomId, date, startHour, endHour);
        if (roomReason != null && !includeUnavailable) return List.of();
        Set<Long> busy = new HashSet<>();
        if (timed && roomReason == null) {
            busy.addAll(db.queryForList("""
                    SELECT seat_id FROM seat_occupation WHERE room_id=? AND date=? AND hour_slot>=? AND hour_slot<?
                    """, Long.class, roomId, date, startHour, endHour));
        }
        return seatMapper.selectList(new LambdaQueryWrapper<Seat>()
                        .eq(Seat::getRoomId, roomId)
                        .eq(Seat::getStatus, Seat.STATUS_ENABLED)
                        .eq(hasPower != null, Seat::getHasPower, hasPower)
                        .orderByAsc(Seat::getSeatNo))
                .stream()
                .map(seat -> SeatResponse.from(seat, busy.contains(seat.getId())
                        ? UnavailableReason.RESERVED : roomReason))
                .filter(seat -> includeUnavailable || seat.unavailableReason() == null)
                .toList();
    }

    private UnavailableReason roomRestriction(Long roomId, LocalDate date, Integer startHour, Integer endHour) {
        if (db.queryForObject("SELECT EXISTS(SELECT 1 FROM repair_off_shelf WHERE room_id=? AND state=0)",
                Boolean.class, roomId)) return UnavailableReason.MAINTENANCE;
        if (date != null && db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM room_allocation_fact WHERE room_id=? AND date=? AND state='BLOCKED'
                AND hour_slot>=? AND hour_slot<?)
                """, Boolean.class, roomId, date, startHour, endHour)) return UnavailableReason.ROOM_BLOCKED;
        return null;
    }

    /** 管理列表保留已停用、维修和被占用的座位。 */
    public List<SeatResponse> listForManagement(long roomId) {
        roomService.requireRoom(roomId);
        return seatMapper.selectList(new LambdaQueryWrapper<Seat>()
                .eq(Seat::getRoomId, roomId)
                .orderByAsc(Seat::getSeatNo)).stream().map(SeatResponse::from).toList();
    }

    /** 批量登记座位（RD-02）；重复编号跳过。*/
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public List<Seat> batchCreate(Long roomId, List<SeatItem> items) {
        roomService.lock(roomId);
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

    /** 座位维护（插座标记/停启用）；停用时清退未来预约（RD-02）。*/
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Seat update(Long seatId, Boolean hasPower, Integer status) {
        Seat seat = seatMapper.selectById(seatId);
        if (seat == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "座位不存在：" + seatId);
        }
        roomService.lock(seat.getRoomId());
        seat = seatMapper.selectById(seatId);
        if (status != null && status != 0 && status != 1) throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        if (hasPower != null) {
            seat.setHasPower(hasPower);
        }
        if (status != null) {
            seat.setStatus(status);
        }
        seatMapper.updateById(seat);
        if (status != null && status == Seat.STATUS_DISABLED) {
            reservationService.cancelFutureBySeat(seatId,
                    Booking.CANCEL_SEAT_DISABLED,
                    NotificationOutbox.TYPE_ROOM_DISABLED_CANCELLED);
        }
        return seat;
    }
}
