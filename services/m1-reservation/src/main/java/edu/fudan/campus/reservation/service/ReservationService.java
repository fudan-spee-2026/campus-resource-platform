package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.error.M1ErrorCode;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 个人座位预约（R1-02/R1-05/R1-06）。
 *
 * <p>预检当前占用和本人预约，按座位、用户分别用小时格唯一键处理并发。
 *
 */
@Service
public class ReservationService {

    private final Clock clock;
    private final BookingMapper bookingMapper;
    private final SeatOccupationMapper occupationMapper;
    private final SeatMapper seatMapper;
    private final RoomMapper roomMapper;
    private final RoomAllocationFactMapper allocationFactMapper;
    private final RepairOffShelfMapper repairMapper;
    private final ConfigService configService;
    private final NotificationOutboxService outboxService;

    public ReservationService(BookingMapper bookingMapper,
                              SeatOccupationMapper occupationMapper,
                              SeatMapper seatMapper,
                              RoomMapper roomMapper,
                              RoomAllocationFactMapper allocationFactMapper,
                              RepairOffShelfMapper repairMapper,
                              ConfigService configService,
                              NotificationOutboxService outboxService, Clock clock) {
        this.clock = clock;
        this.bookingMapper = bookingMapper;
        this.occupationMapper = occupationMapper;
        this.seatMapper = seatMapper;
        this.roomMapper = roomMapper;
        this.allocationFactMapper = allocationFactMapper;
        this.repairMapper = repairMapper;
        this.configService = configService;
        this.outboxService = outboxService;
    }

    /** 直查（避免与 RoomService 循环依赖）：启用中教室，否则 NOT_FOUND。 */
    private Room requireEnabledRoom(Long roomId) {
        Room room = roomMapper.lock(roomId);
        if (room == null || room.getStatus() != Room.STATUS_ENABLED) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "教室不存在或未开放：" + roomId);
        }
        return room;
    }

    /** 创建预约（R1-02）：校验 + 预检 + 占格写入，同事务。 */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Booking create(String userId, Long seatId, LocalDate date, int startHour, int endHour) {
        Seat seat = seatMapper.selectById(seatId);
        if (seat == null || seat.getStatus() != Seat.STATUS_ENABLED) {
            throw new BusinessException(M1ErrorCode.SEAT_NOT_FOUND);
        }
        Room room = requireEnabledRoom(seat.getRoomId());
        seat = seatMapper.selectById(seatId);
        if (seat.getStatus() != Seat.STATUS_ENABLED) throw new BusinessException(M1ErrorCode.SEAT_NOT_FOUND);
        if (!edu.fudan.campus.common.security.Actor.current().canBook(room.getDepartment()))
            throw new BusinessException(CommonErrorCode.FORBIDDEN, "仅限本院系预约");
        validateHours(room, date, startHour, endHour);
        precheckConflicts(seat, date, startHour, endHour);
        // 直接查预约单，覆盖 V6 前没有 user_id 的占用记录。左闭右开，首尾相接可约。
        if (bookingMapper.exists(new LambdaQueryWrapper<Booking>()
                .eq(Booking::getUserId, userId)
                .eq(Booking::getDate, date)
                .in(Booking::getStatus, Booking.STATUS_PENDING_SIGNIN, Booking.STATUS_CHECKED_IN)
                .lt(Booking::getStartHour, endHour)
                .gt(Booking::getEndHour, startHour))) {
            throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT, "你在该时段已有预约，请到「我的预约」查看");
        }

        Booking booking = new Booking();
        booking.setUserId(userId);
        booking.setSeatId(seat.getId());
        booking.setRoomId(room.getId());
        booking.setDate(date);
        booking.setStartHour(startHour);
        booking.setEndHour(endHour);
        booking.setStatus(Booking.STATUS_PENDING_SIGNIN);
        try {
            bookingMapper.insert(booking);
            for (int slot = startHour; slot < endHour; slot++) {
                SeatOccupation occupation = new SeatOccupation();
                occupation.setUserId(userId);
                occupation.setSeatId(seat.getId());
                occupation.setRoomId(room.getId());
                occupation.setDate(date);
                occupation.setHourSlot(slot);
                occupation.setSource(SeatOccupation.SOURCE_SELF);
                occupation.setBookingId(booking.getId());
                occupationMapper.insert(occupation);
            }
        } catch (DuplicateKeyException e) {
            // 不同教室的请求可以同时通过预检。任一小时冲突，回滚整笔预约及已写入的小时格。
            throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT, "座位或个人预约时段冲突，请刷新后重试");
        }
        // 回读 DB 默认列（createdAt/updatedAt），响应不出现 null
        return bookingMapper.selectById(booking.getId());
    }

    /** 校验整点区间：范围、长度上限（可调）、教室开放时间窗。 */
    void validateHours(Room room, LocalDate date, int startHour, int endHour) {
        if (date == null || startHour < 0 || endHour > 24 || startHour >= endHour) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "时段非法（整点 0-24，start<end）");
        }
        int maxHours = configService.getInt(SystemConfig.KEY_MAX_HOURS, 4);
        if (endHour - startHour > maxHours) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST,
                    "单次预约最多 " + maxHours + " 小时");
        }
        if (!date.atTime(startHour, 0).isAfter(LocalDateTime.now(clock))) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "不能预约过去的时段");
        }
        int open = room.getOpenTime().getHour();
        int close = room.getCloseTime().getHour() == 0 ? 24 : room.getCloseTime().getHour();
        for (int slot = startHour; slot < endHour; slot++) {
            if (slot < open || slot + 1 > close) {
                throw new BusinessException(M1ErrorCode.OUT_OF_OPEN_HOURS,
                        room.getName() + " 开放时间 " + room.getOpenTime() + "-" + room.getCloseTime());
            }
        }
    }

    /** 第一层预检（友好报错）：整教室事实 / 维修状态 / 个人占格。 */
    private void precheckConflicts(Seat seat, LocalDate date, int startHour, int endHour) {
        Long blocked = allocationFactMapper.selectCount(new LambdaQueryWrapper<RoomAllocationFact>()
                .eq(RoomAllocationFact::getRoomId, seat.getRoomId())
                .eq(RoomAllocationFact::getDate, date)
                .eq(RoomAllocationFact::getState, RoomAllocationFact.STATE_BLOCKED)
                .between(RoomAllocationFact::getHourSlot, startHour, endHour - 1));
        if (blocked > 0) {
            throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT, "该教室此时段已被整教室预约");
        }
        Long repairing = repairMapper.selectCount(new LambdaQueryWrapper<RepairOffShelf>()
                .eq(RepairOffShelf::getRoomId, seat.getRoomId())
                .eq(RepairOffShelf::getState, RepairOffShelf.STATE_OFF_SHELF));
        if (repairing > 0) {
            throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT, "该教室维修下架中");
        }
        Long occupied = occupationMapper.selectCount(new LambdaQueryWrapper<SeatOccupation>()
                .eq(SeatOccupation::getSeatId, seat.getId())
                .eq(SeatOccupation::getDate, date)
                .between(SeatOccupation::getHourSlot, startHour, endHour - 1));
        if (occupied > 0) {
            throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT, "该座位时段已被占用");
        }
    }

    public Booking requireOwn(String userId, Long bookingId) {
        Booking booking = bookingMapper.selectById(bookingId);
        if (booking == null || !booking.getUserId().equals(userId)) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "预约不存在");
        }
        return booking;
    }

    /** 取消本人预约（开始前）。 */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Booking cancelOwn(String userId, Long bookingId) {
        Booking booking = lockOwn(userId, bookingId);
        if (booking.getStatus() != Booking.STATUS_PENDING_SIGNIN
                || !LocalDateTime.now(clock).isBefore(booking.getDate().atTime(booking.getStartHour(), 0, 0))) {
            throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT, "预约已开始或已取消，无法取消");
        }
        return cancel(booking, Booking.CANCEL_USER);
    }

    private Booking lockOwn(String userId, Long bookingId) {
        Booking booking = bookingMapper.selectOne(new LambdaQueryWrapper<Booking>()
                .eq(Booking::getId, bookingId).eq(Booking::getUserId, userId).last("FOR UPDATE"));
        if (booking == null) throw new BusinessException(CommonErrorCode.NOT_FOUND);
        return booking;
    }

    /** R1-08：本人提前离开。与到期任务串行，重复请求不再释放占用。 */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Booking checkout(String userId, Long bookingId) {
        Booking booking = lockOwn(userId, bookingId);
        if (booking.getCheckoutTime() != null) return booking;
        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        LocalDateTime end = booking.getDate().atStartOfDay().plusHours(booking.getEndHour());
        if (booking.getStatus() != Booking.STATUS_CHECKED_IN || !now.isBefore(end)) {
            throw new BusinessException(M1ErrorCode.RESOURCE_CONFLICT, "仅已签到且未结束的预约可以提前离开");
        }
        booking.setStatus(Booking.STATUS_COMPLETED);
        booking.setCheckoutTime(now);
        bookingMapper.updateById(booking);

        // 提前签到可能跨日。只保留离开前已完整使用的小时格，原始预约时段不变。
        int firstReleased = now.toLocalDate().isBefore(booking.getDate()) ? 0 : now.getHour();
        occupationMapper.delete(new LambdaQueryWrapper<SeatOccupation>()
                .eq(SeatOccupation::getBookingId, bookingId)
                .eq(SeatOccupation::getSource, SeatOccupation.SOURCE_SELF)
                .ge(SeatOccupation::getHourSlot, firstReleased));
        return booking;
    }

    /** 再次预约（R1-06）：按原座位/时段重放（日期可覆盖），重新过全部校验。 */
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Booking repeat(String userId, Long bookingId, LocalDate newDate) {
        Booking origin = requireOwn(userId, bookingId);
        return create(userId, origin.getSeatId(),
                newDate != null ? newDate : origin.getDate(),
                origin.getStartHour(), origin.getEndHour());
    }

    public List<Booking> listMine(String userId, Integer status) {
        return bookingMapper.selectList(new LambdaQueryWrapper<Booking>()
                .eq(Booking::getUserId, userId)
                .eq(status != null, Booking::getStatus, status)
                .orderByDesc(Booking::getDate).orderByDesc(Booking::getStartHour));
    }

    /** 取消并释放占格（取消原因进 cancel_reason，溯源）。 */
    public Booking cancel(Booking booking, String reason) {
        booking.setStatus(Booking.STATUS_CANCELLED);
        booking.setCancelReason(reason);
        bookingMapper.updateById(booking);
        occupationMapper.delete(new LambdaQueryWrapper<SeatOccupation>()
                .eq(SeatOccupation::getBookingId, booking.getId()));
        return booking;
    }

    /**
     * 清退某教室未来的全部待签到预约（维修下架/教室停用），逐单发通知。
     */
    public List<Booking> cancelFutureByRoom(Long roomId, String reason, String notifyType) {
        List<Booking> future = bookingMapper.selectList(new LambdaQueryWrapper<Booking>()
                .eq(Booking::getRoomId, roomId)
                .eq(Booking::getStatus, Booking.STATUS_PENDING_SIGNIN)
                .ge(Booking::getDate, LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))).last("FOR UPDATE"));
        return cancelEach(future, reason, notifyType);
    }

    /** 清退某座位未来的全部待签到预约（座位停用）。 */
    public List<Booking> cancelFutureBySeat(Long seatId, String reason, String notifyType) {
        List<Booking> future = bookingMapper.selectList(new LambdaQueryWrapper<Booking>()
                .eq(Booking::getSeatId, seatId)
                .eq(Booking::getStatus, Booking.STATUS_PENDING_SIGNIN)
                .ge(Booking::getDate, LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))).last("FOR UPDATE"));
        return cancelEach(future, reason, notifyType);
    }

    private List<Booking> cancelEach(List<Booking> bookings, String reason, String notifyType) {
        List<Booking> cancelled = new ArrayList<>();
        for (Booking booking : bookings) {
            cancelled.add(cancel(booking, reason));
            Room room = roomMapper.selectById(booking.getRoomId());
            Seat seat = seatMapper.selectById(booking.getSeatId());
            outboxService.enqueue(notifyType, booking,
                    room == null ? null : room.getName(),
                    seat == null ? null : seat.getSeatNo());
        }
        return cancelled;
    }
}
