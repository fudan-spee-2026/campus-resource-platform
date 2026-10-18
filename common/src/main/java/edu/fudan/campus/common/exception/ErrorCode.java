package edu.fudan.campus.common.exception;

/**
 * 错误码契约：三服务共用一套编码规则。
 *
 * <p>约定：5 位数字，前 3 位对齐 HTTP 语义（400/401/403/404/409/500），
 * 后 2 位为模块内序号。各服务如需扩展自定义错误码，实现本接口即可，
 * 不得复用 {@link CommonErrorCode} 已占用的取值。
 */
public interface ErrorCode {

    /** 错误码，0 保留给成功（见 ApiResponse#SUCCESS_CODE）。 */
    int getCode();

    /** 默认错误文案。 */
    String getMessage();
}
