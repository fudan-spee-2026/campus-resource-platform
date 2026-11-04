package edu.fudan.campus.reservation.controller;
import edu.fudan.campus.reservation.entity.*;
import edu.fudan.campus.reservation.mapper.*;
import edu.fudan.campus.reservation.dto.*;
import edu.fudan.campus.reservation.service.*;

import edu.fudan.campus.common.contract.RoomBlockRequest;
import edu.fudan.campus.common.contract.SeatOffShelfRequest;
import edu.fudan.campus.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 跨模块写回入口（RX-01/RX-02；契约见 docs/api/README.md 与 common/contract）。
 *
 * <p>TODO(C10/C11/E03)：待三组 ADR 落定服务 token 后收紧——
 * /integration/rooms/block 仅 m2-classroom 服务身份（permissions=[integration:rooms:block]），
 * /integration/rooms/off-shelf 仅 m3-maintenance，allocations 查询仅 m2。
 * TODO(A08)：拒绝路径（40901 等）目前 data 为空；快照冻结时评估 data 携带 BlockOutcome。
 */
@RestController
@RequestMapping("/integration/rooms")
public class IntegrationController {

    private final IntegrationService integrationService;

    public IntegrationController(IntegrationService integrationService) {
        this.integrationService = integrationService;
    }

    /** M2 审批通过 → BLOCK（锁定时段全部座位）；驳回/超时 → RELEASE。refId 幂等（RX-01）。 */
    @PostMapping("/block")
    public ApiResponse<IntegrationService.BlockOutcome> block(@Valid @RequestBody RoomBlockRequest request) {
        return ApiResponse.ok(integrationService.block(request));
    }

    /** M3 维修中 → OFF_SHELF（整间下架）；验收通过 → RESTORE。workOrderId 幂等（RX-02）。 */
    @PostMapping("/off-shelf")
    public ApiResponse<String> offShelf(@Valid @RequestBody SeatOffShelfRequest request) {
        return ApiResponse.ok(integrationService.offShelf(request));
    }

    /** A09：M2 按归属核查当前权威占用状态（BLOCKED/RELEASED/NONE + effectiveVersion）。 */
    @GetMapping("/allocations/{allocationRef}")
    public ApiResponse<IntegrationService.BlockOutcome> allocationStatus(
            @PathVariable String allocationRef) {
        return ApiResponse.ok(integrationService.allocationStatus(allocationRef));
    }
}
