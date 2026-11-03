package edu.fudan.campus.reservation.checkin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import edu.fudan.campus.reservation.booking.Booking;
import edu.fudan.campus.reservation.booking.BookingMapper;
import edu.fudan.campus.reservation.config.ConfigService;
import edu.fudan.campus.reservation.config.SystemConfig;
import edu.fudan.campus.reservation.room.Room;
import edu.fudan.campus.reservation.room.RoomService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 动态签到（R1-03）：签到码与教室关联、按时轮换；学生录码签到。
 *
 * <p>TODO(V4 调度)：@Scheduled 定时预生成下一周期签到码（当前为大屏首次读取时惰性生成）；
 * 二维码渲染归前端（M1 只出数字码，ADR-002 待定不阻塞）。
 */
@Service
public class CheckinService {

    private final CheckinCodeMapper codeMapper;
    private final BookingMapper bookingMapper;
    private final RoomService roomService;
    private final ConfigService configService;
    private final SecureRandom random = new SecureRandom();

    public CheckinService(CheckinCodeMapper codeMapper, BookingMapper bookingMapper,
                          RoomService roomService, ConfigService configService) {
        this.codeMapper = codeMapper;
        this.bookingMapper = bookingMapper;
        this.roomService = roomService;
        this.configService = configService;
    }

    /** 教室大屏获取当前有效签到码；无有效码则立即生成（轮换周期可配）。 */
    public CheckinCode currentCode(Long roomId) {
        roomService.requireEnabledRoom(roomId);
        LocalDateTime now = LocalDateTime.now();
        CheckinCode valid = codeMapper.selectOne(new LambdaQueryWrapper<CheckinCode>()
                .eq(CheckinCode::getRoomId, roomId)
                .le(CheckinCode::getValidFrom, now)
                .gt(CheckinCode::getValidTo, now)
                .orderByDesc(CheckinCode::getValidFrom)
                .last("LIMIT 1"));
        if (valid != null) {
            return valid;
        }
        int rotateSeconds = configService.getInt(SystemConfig.KEY_CODE_ROTATE, 300);
        CheckinCode code = new CheckinCode();
        code.setRoomId(roomId);
        code.setCode(String.format("%06d", random.nextInt(1_000_000)));
        code.setValidFrom(now);
        code.setValidTo(now.plusSeconds(rotateSeconds));
        codeMapper.insert(code);
        return code;
    }

    /** 学生录码签到：码 → 教室 → 本人当日待签预约 → CHECKED_IN。 */
    @Transactional
    public Booking checkin(String userId, String code) {
        LocalDateTime now = LocalDateTime.now();
        CheckinCode valid = codeMapper.selectOne(new LambdaQueryWrapper<CheckinCode>()
                .eq(CheckinCode::getCode, code == null ? "" : code.trim())
                .le(CheckinCode::getValidFrom, now)
                .gt(CheckinCode::getValidTo, now)
                .orderByDesc(CheckinCode::getValidFrom)
                .last("LIMIT 1"));
        if (valid == null) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "签到码无效或已过期");
        }
        int noshowMinutes = configService.getInt(SystemConfig.KEY_NOSHOW_CANCEL, 15);
        List<Booking> candidates = bookingMapper.selectList(new LambdaQueryWrapper<Booking>()
                .eq(Booking::getUserId, userId)
                .eq(Booking::getRoomId, valid.getRoomId())
                .eq(Booking::getDate, LocalDate.now())
                .eq(Booking::getStatus, Booking.STATUS_PENDING_SIGNIN)
                .orderByAsc(Booking::getStartHour));
        for (Booking booking : candidates) {
            LocalDateTime start = booking.getDate().atTime(booking.getStartHour(), 0, 0);
            // 允许开始前 60 分钟内签到；开始后超过违约窗口则等调度取消（V5）
            if (!now.isBefore(start.minusMinutes(60)) && now.isBefore(start.plusMinutes(noshowMinutes))) {
                booking.setStatus(Booking.STATUS_CHECKED_IN);
                booking.setCheckinTime(now);
                bookingMapper.updateById(booking);
                return booking;
            }
        }
        throw new BusinessException(CommonErrorCode.NOT_FOUND,
                "没有匹配的待签到预约（教室：" + roomIdName(valid.getRoomId()) + "）");
    }

    private String roomIdName(Long roomId) {
        Room room = roomService.requireEnabledRoom(roomId);
        return room.getName();
    }
}
