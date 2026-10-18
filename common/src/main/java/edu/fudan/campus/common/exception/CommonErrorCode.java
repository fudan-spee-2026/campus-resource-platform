package edu.fudan.campus.common.exception;

/**
 * 三服务通用错误码。
 *
 * <p>取值规则见 {@link ErrorCode}。业务专用错误码由各服务自行扩展。
 */
public enum CommonErrorCode implements ErrorCode {

    /** 请求参数不合法 */
    BAD_REQUEST(40000, "请求参数不合法"),

    /** 未登录或凭证无效/过期 */
    UNAUTHORIZED(40100, "未登录或凭证已失效"),

    /** 已登录但无权限 */
    FORBIDDEN(40300, "无权执行该操作"),

    /** 资源不存在 */
    NOT_FOUND(40400, "资源不存在"),

    /** 状态冲突（座位时段冲突、重复提交等） */
    CONFLICT(40900, "状态冲突"),

    /** 服务端内部错误 */
    INTERNAL_ERROR(50000, "服务内部错误");

    private final int code;
    private final String message;

    CommonErrorCode(int code, String message) {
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
