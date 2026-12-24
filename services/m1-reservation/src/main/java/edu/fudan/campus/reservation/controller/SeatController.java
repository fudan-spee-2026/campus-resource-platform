package edu.fudan.campus.reservation.controller;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import edu.fudan.campus.common.response.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 座位接口（外部经 nginx 即 /api/m1/rooms/{id}/seats）。
 */
@RestController
@RequestMapping("/rooms/{roomId}/seats")
public class SeatController {

    private final SeatService seatService;

    public SeatController(SeatService seatService) {
        this.seatService = seatService;
    }

    /** 教室座位列表，支持插座筛选（R1-01）。 */
    @GetMapping
    public ApiResponse<List<SeatResponse>> list(
            @PathVariable Long roomId,
            @RequestParam(required = false) Boolean hasPower,
            @RequestParam(required = false) java.time.LocalDate date,
            @RequestParam(required = false) Integer startHour,
            @RequestParam(required = false) Integer endHour,
            @RequestParam(defaultValue = "false") boolean includeUnavailable) {
        return ApiResponse.ok(seatService.listSeats(roomId, hasPower, date, startHour, endHour, includeUnavailable));
    }
}
