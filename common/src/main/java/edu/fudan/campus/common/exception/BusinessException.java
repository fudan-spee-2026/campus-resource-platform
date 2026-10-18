package edu.fudan.campus.common.exception;

/**
 * 业务异常：携带 {@link ErrorCode}，由各服务的全局异常处理器
 * 统一转成 {@code ApiResponse} 返回，不打印堆栈（属可预期业务失败）。
 */
public class BusinessException extends RuntimeException {

    private final transient ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
