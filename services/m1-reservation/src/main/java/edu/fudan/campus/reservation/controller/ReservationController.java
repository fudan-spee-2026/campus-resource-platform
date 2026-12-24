package edu.fudan.campus.reservation.controller;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import edu.fudan.campus.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/**
 * 个人预约接口（R1-02/R1-05/R1-06；外部经 nginx 即 /api/m1/reservations）。
 *
 */
@RestController
@RequestMapping("/reservations")
public class ReservationController {

    private final ReservationService reservationService;
    private final ConfigService configService;
    private final RoomMapper roomMapper;
    private final SeatMapper seatMapper;

    public ReservationController(ReservationService reservationService,
                                 RoomMapper roomMapper, SeatMapper seatMapper, ConfigService configService) {
        this.configService = configService;
        this.reservationService = reservationService;
        this.roomMapper = roomMapper;
        this.seatMapper = seatMapper;
    }

    /** 仅公开学生预约所需的上限。 */
    @GetMapping("/policy")
    public ApiResponse<java.util.Map<String, Integer>> policy() {
        return ApiResponse.ok(java.util.Map.of("maxHours", configService.getInt(SystemConfig.KEY_MAX_HOURS, 4)));
    }

    /** 创建预约（R1-02）：整点、≤max-hours、开放时间、冲突双层检测。 */
    @PostMapping
    public ResponseEntity<ApiResponse<ReservationResponse>> create(
            @RequestAttribute("userId") String userId,
            @Valid @RequestBody ReservationCreateRequest request) {
        Booking booking = reservationService.create(userId, request.seatId(),
                request.date(), request.startHour(), request.endHour());
        return ResponseEntity.created(URI.create("/reservations/" + booking.getId()))
                .body(ApiResponse.ok(toResponse(booking)));
    }

    /** 本人历史预约（R1-06）；status 可选过滤。 */
    @GetMapping
    public ApiResponse<List<ReservationResponse>> listMine(
            @RequestAttribute("userId") String userId,
            @RequestParam(required = false) Integer status) {
        return ApiResponse.ok(reservationService.listMine(userId, status).stream()
                .map(this::toResponse).toList());
    }

    /** 预约详情（本人）。 */
    @GetMapping("/{id}")
    public ApiResponse<ReservationResponse> get(
            @RequestAttribute("userId") String userId, @PathVariable Long id) {
        return ApiResponse.ok(toResponse(reservationService.requireOwn(userId, id)));
    }

    /** 取消本人预约（开始前）。 */
    @DeleteMapping("/{id}")
    public ApiResponse<ReservationResponse> cancel(
            @RequestAttribute("userId") String userId, @PathVariable Long id) {
        return ApiResponse.ok(toResponse(reservationService.cancelOwn(userId, id)));
    }

    @PostMapping("/{id}/checkout")
    public ApiResponse<ReservationResponse> checkout(
            @RequestAttribute("userId") String userId, @PathVariable Long id) {
        return ApiResponse.ok(toResponse(reservationService.checkout(userId, id)));
    }

    /** 再次预约（R1-06）：原座位/时段重放，日期可覆盖。 */
    @PostMapping("/{id}/repeat")
    public ResponseEntity<ApiResponse<ReservationResponse>> repeat(
            @RequestAttribute("userId") String userId, @PathVariable Long id,
            @RequestBody(required = false) RepeatRequest request) {
        Booking booking = reservationService.repeat(userId, id, request == null ? null : request.date());
        return ResponseEntity.created(URI.create("/reservations/" + booking.getId()))
                .body(ApiResponse.ok(toResponse(booking)));
    }

    private ReservationResponse toResponse(Booking booking) {
        Room room = roomMapper.selectById(booking.getRoomId());
        Seat seat = seatMapper.selectById(booking.getSeatId());
        return ReservationResponse.from(booking,
                room == null ? null : room.getName(),
                seat == null ? null : seat.getSeatNo());
    }
}
