package edu.fudan.campus.reservation.error;

import edu.fudan.campus.common.exception.ErrorCode;

/**
 * M1 业务错误码（A08 码表，随契约快照冻结）。
 *
 * <p>沿用 common 5 位段位：前 3 位对齐 HTTP 状态。机器可区分，不得靠 message 承载语义。
 */
public enum M1ErrorCode implements ErrorCode {

    /** 教室不存在 */
    ROOM_NOT_FOUND(40401, "教室不存在"),

    /** 座位不存在或已停用 */
    SEAT_NOT_FOUND(40402, "座位不存在或已停用"),

    /** 目标时段已被个人预约/整教室占用/维修占用（资源冲突） */
    RESOURCE_CONFLICT(40901, "目标时段已被占用"),

    /** 同 refId 不同载荷（幂等冲突，非资源冲突） */
    IDEMPOTENT_PAYLOAD_MISMATCH(40902, "同 refId 载荷不一致"),

    /** 新 BLOCK 的 validBefore 已过（A07） */
    COMMAND_EXPIRED(40903, "占用命令已过期"),

    /** 教室当前停用 */
    ROOM_DISABLED(40904, "教室已停用"),

    /** 教室无任何启用座位（A03） */
    NO_ACTIVE_SEATS(40905, "教室无可用座位"),

    /** hourSlots 超出开放时间窗 */
    OUT_OF_OPEN_HOURS(40906, "超出教室开放时间");

    private final int code;
    private final String message;

    M1ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    @Override
    public int getCode() {
        return code;
    }

    @Override
    public String getMessage() {
        return message;
    }
}
