package edu.fudan.campus.reservation.config;

import edu.fudan.campus.common.response.ApiResponse;
import edu.fudan.campus.reservation.config.dto.ConfigUpdateRequest;
import edu.fudan.campus.reservation.room.Room;
import edu.fudan.campus.reservation.room.RoomService;
import edu.fudan.campus.reservation.room.dto.RoomResponse;
import edu.fudan.campus.reservation.room.dto.RoomUpdateRequest;
import edu.fudan.campus.reservation.seat.Seat;
import edu.fudan.campus.reservation.seat.SeatService;
import edu.fudan.campus.reservation.seat.dto.SeatBatchRequest;
import edu.fudan.campus.reservation.seat.dto.SeatResponse;
import edu.fudan.campus.reservation.seat.dto.SeatUpdateRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端接口（RD-01/RD-02/系统参数）。
 *
 * <p>TODO(C03/C07)：全部待接入 JWT + RBAC（room:manage / seat:manage），
 * 当前 SecurityConfig permitAll 过渡态，严禁在联调环境暴露公网。
 */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final RoomService roomService;
    private final SeatService seatService;
    private final ConfigService configService;

    public AdminController(RoomService roomService, SeatService seatService, ConfigService configService) {
        this.roomService = roomService;
        this.seatService = seatService;
        this.configService = configService;
    }

    /** 管理视图教室列表（含停用）。 */
    @GetMapping("/rooms")
    public ApiResponse<List<RoomResponse>> listRooms(@RequestParam(defaultValue = "true") boolean includeDisabled) {
        return ApiResponse.ok(roomService.listAll(includeDisabled).stream()
                .map(RoomResponse::from).toList());
    }

    /** 教室维护：开放时间/院系/停启用；停用即清退未来预约（RD-01）。 */
    @PatchMapping("/rooms/{roomId}")
    public ApiResponse<RoomResponse> updateRoom(
            @PathVariable Long roomId, @RequestBody RoomUpdateRequest request) {
        Room room = roomService.update(roomId, request.building(), request.department(),
                request.openTime(), request.closeTime(), request.status());
        return ApiResponse.ok(RoomResponse.from(room));
    }

    /** 批量登记座位（RD-02，重复编号幂等跳过）。 */
    @PostMapping("/rooms/{roomId}/seats")
    public ApiResponse<List<SeatResponse>> createSeats(
            @PathVariable Long roomId, @Valid @RequestBody SeatBatchRequest request) {
        return ApiResponse.ok(seatService.batchCreate(roomId, request.seats()).stream()
                .map(SeatResponse::from).toList());
    }

    /** 座位维护：插座标记/停启用；停用即清退未来预约（RD-02）。 */
    @PatchMapping("/seats/{seatId}")
    public ApiResponse<SeatResponse> updateSeat(
            @PathVariable Long seatId, @RequestBody SeatUpdateRequest request) {
        Seat seat = seatService.update(seatId, request.hasPower(), request.status());
        return ApiResponse.ok(SeatResponse.from(seat));
    }

    /** 系统参数列表（任务书"参数可调"）。 */
    @GetMapping("/configs")
    public ApiResponse<List<SystemConfig>> listConfigs() {
        return ApiResponse.ok(configService.listAll());
    }

    /** 调整系统参数（如 booking.max-hours）。非法值由 DB/解析兜底。 */
    @PutMapping("/configs/{key}")
    public ApiResponse<SystemConfig> updateConfig(
            @PathVariable String key, @Valid @RequestBody ConfigUpdateRequest request) {
        return ApiResponse.ok(configService.update(key, request.value()));
    }
}
