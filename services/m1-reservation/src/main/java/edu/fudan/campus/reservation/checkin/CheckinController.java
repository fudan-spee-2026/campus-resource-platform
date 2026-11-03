package edu.fudan.campus.reservation.checkin;

import edu.fudan.campus.common.response.ApiResponse;
import edu.fudan.campus.reservation.booking.Booking;
import edu.fudan.campus.reservation.checkin.dto.CheckinCodeResponse;
import edu.fudan.campus.reservation.checkin.dto.CheckinRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 动态签到接口（R1-03）。
 *
 * <p>大屏取码无需身份（教室公开展示）；学生签到身份同 ReservationController 的 TODO(C02/C03)。
 */
@RestController
public class CheckinController {

    private final CheckinService checkinService;

    public CheckinController(CheckinService checkinService) {
        this.checkinService = checkinService;
    }

    /** 学生录码签到：码 → 教室 → 本人当日待签预约。 */
    @PostMapping("/checkins")
    public ApiResponse<Booking> checkin(
            @RequestHeader("X-User-Id") String userId,
            @Valid @RequestBody CheckinRequest request) {
        return ApiResponse.ok(checkinService.checkin(userId, request.code()));
    }

    /** 教室大屏当前签到码（轮询刷新展示）。 */
    @GetMapping("/rooms/{roomId}/checkin-code")
    public ApiResponse<CheckinCodeResponse> currentCode(@PathVariable Long roomId) {
        return ApiResponse.ok(CheckinCodeResponse.from(checkinService.currentCode(roomId)));
    }
}
