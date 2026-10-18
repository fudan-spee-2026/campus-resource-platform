package edu.fudan.campus.common.contract;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;

/**
 * M2 → M1 整教室时段锁定/解除请求（首批已定契约，见 docs/api/README.md）。
 *
 * <p>审批通过 → {@code BLOCK}（M1 锁定该教室时段全部座位）；
 * 驳回或超时撤销 → {@code RELEASE}。{@code refId} 为幂等键，
 * 同一 refId 重复提交须返回相同结果，不产生二次副作用。
 *
 * @param roomId   M1 教室 ID
 * @param date     目标日期
 * @param hourSlots 整点时段列表（0-23，含两端语义由 M1 定义）
 * @param action   BLOCK / RELEASE
 * @param refId    幂等键（M2 侧建议用申请单 ID + 动作）
 */
public record RoomBlockRequest(
        @NotNull Long roomId,
        @NotNull LocalDate date,
        @NotEmpty List<Integer> hourSlots,
        @NotNull BlockAction action,
        @NotBlank String refId) {

    public enum BlockAction {
        /** 锁定（审批通过） */
        BLOCK,
        /** 解除（驳回/超时撤销） */
        RELEASE
    }
}
