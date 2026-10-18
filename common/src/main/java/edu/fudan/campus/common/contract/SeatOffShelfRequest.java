package edu.fudan.campus.common.contract;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * M3 → M1 整间座位下架/恢复请求（首批已定契约，见 docs/api/README.md）。
 *
 * <p>工单进入维修中 → {@code OFF_SHELF}（整间教室座位下架，禁止预约）；
 * 验收通过 → {@code RESTORE}（恢复上架）。{@code workOrderId} 同时是幂等键。
 *
 * @param roomId      M1 教室 ID
 * @param workOrderId M3 维修工单 ID（幂等键）
 * @param action      OFF_SHELF / RESTORE
 */
public record SeatOffShelfRequest(
        @NotNull Long roomId,
        @NotBlank String workOrderId,
        @NotNull OffShelfAction action) {

    public enum OffShelfAction {
        /** 维修下架 */
        OFF_SHELF,
        /** 验收通过恢复 */
        RESTORE
    }
}
