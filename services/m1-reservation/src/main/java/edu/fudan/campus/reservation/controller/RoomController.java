package edu.fudan.campus.reservation.controller;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import edu.fudan.campus.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/**
 * 教室接口（外部经 nginx 即 /api/m1/rooms）。
 */
@RestController
@RequestMapping("/rooms")
public class RoomController {

    private final RoomService roomService;

    public RoomController(RoomService roomService) {
        this.roomService = roomService;
    }

    /** 教室列表（R1-01 查询入口）。 */
    @GetMapping
    public ApiResponse<List<RoomResponse>> list(
            @org.springframework.web.bind.annotation.RequestParam(required=false) String building,
            @org.springframework.web.bind.annotation.RequestParam(required=false) String department) {
        return ApiResponse.ok(roomService.listEnabled(building,department));
    }

    /** 登记教室（RD-01，管理员操作）。 */
    @PostMapping
    public ResponseEntity<ApiResponse<RoomResponse>> create(@Valid @RequestBody RoomCreateRequest request) {
        RoomResponse room = roomService.create(request);
        return ResponseEntity.created(URI.create("/rooms/" + room.id())).body(ApiResponse.ok(room));
    }
}
