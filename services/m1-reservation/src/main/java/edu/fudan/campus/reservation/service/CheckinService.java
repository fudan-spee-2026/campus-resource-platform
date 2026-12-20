package edu.fudan.campus.reservation.service;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 动态签到（R1-03）：签到码与教室关联、按时轮换；学生录码签到。
 *
 * 大屏按需读取，过期轮换时按教室串行生成。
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
    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public CheckinCode currentCode(Long roomId) {
        roomService.lock(roomId);
        roomService.requireEnabledRoom(roomId);
        // 截断到整秒：MySQL DATETIME(0) 对小数秒四舍五入进位，
        // 同秒内的查询会因 valid_from 被进位而落空（bug⑥，实测复现）
        LocalDateTime now = LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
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
        LocalDateTime now = LocalDateTime.now(java.time.ZoneId.of("Asia/Shanghai")).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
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
                .between(Booking::getDate, now.toLocalDate().minusDays(1), now.toLocalDate().plusDays(1))
                .eq(Booking::getStatus, Booking.STATUS_PENDING_SIGNIN)
                .orderByAsc(Booking::getDate).orderByAsc(Booking::getStartHour).last("FOR UPDATE"));
        for (Booking booking : candidates) {
            LocalDateTime start = booking.getDate().atTime(booking.getStartHour(), 0, 0);
            // 提前窗口可配（checkin.pre-window-minutes，默认 60）；开始后超过违约窗口则等调度取消（V5）
            int preWindow = configService.getInt(SystemConfig.KEY_CHECKIN_PRE_WINDOW, 60);
            if (!now.isBefore(start.minusMinutes(preWindow)) && now.isBefore(start.plusMinutes(noshowMinutes))) {
                booking.setStatus(Booking.STATUS_CHECKED_IN);
                booking.setCheckinTime(now);
                bookingMapper.updateById(booking);
                return bookingMapper.selectById(booking.getId()); // 回读 DB 默认列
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
