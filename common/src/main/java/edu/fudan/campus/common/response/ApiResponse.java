package edu.fudan.campus.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.fudan.campus.common.exception.ErrorCode;

/**
 * 统一响应结构 {@code {code, message, data}}。
 *
 * <p>三个服务的全部对外 JSON 均用本结构包装（ADR-002 已定不变项）。
 * {@code code = 0} 表示成功，非 0 取值见 {@link edu.fudan.campus.common.exception.CommonErrorCode}。
 *
 * @param <T> 业务数据类型
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {

    public static final int SUCCESS_CODE = 0;

    private final int code;
    private final String message;
    private final T data;

    private ApiResponse(int code, String message, T data) {
        this.code = code;
        this.message = message;
        this.data = data;
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(SUCCESS_CODE, "ok", data);
    }

    public static ApiResponse<Void> ok() {
        return new ApiResponse<>(SUCCESS_CODE, "ok", null);
    }

    public static ApiResponse<Void> fail(ErrorCode errorCode) {
        return new ApiResponse<>(errorCode.getCode(), errorCode.getMessage(), null);
    }

    public static ApiResponse<Void> fail(ErrorCode errorCode, String message) {
        return new ApiResponse<>(errorCode.getCode(), message, null);
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public T getData() {
        return data;
    }
}
