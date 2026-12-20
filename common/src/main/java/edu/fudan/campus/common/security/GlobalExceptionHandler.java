package edu.fudan.campus.common.security;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.response.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 统一异常 → {@link ApiResponse}。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 业务异常：可预期失败，按错误码返回，不打印堆栈。 */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException e) {
        return ResponseEntity.status(httpStatusOf(e.getErrorCode().getCode()))
                .body(ApiResponse.fail(e.getErrorCode(), e.getMessage()));
    }

    /** 参数校验失败。 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + " " + err.getDefaultMessage())
                .findFirst().orElse("请求参数不合法");
        return ResponseEntity.badRequest().body(ApiResponse.fail(
                edu.fudan.campus.common.exception.CommonErrorCode.BAD_REQUEST, message));
    }

    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    public ResponseEntity<ApiResponse<Void>> duplicate() {
        return handleBusiness(new BusinessException(edu.fudan.campus.common.exception.CommonErrorCode.CONFLICT));
    }

    @ExceptionHandler(org.springframework.web.client.RestClientException.class)
    public ResponseEntity<ApiResponse<Void>> upstream(org.springframework.web.client.RestClientException ex) {
        if (ex instanceof org.springframework.web.client.HttpClientErrorException client) {
            if (client.getStatusCode().value() == 409) return duplicate();
            if (client.getStatusCode().value() == 400)
                return handleBusiness(new BusinessException(edu.fudan.campus.common.exception.CommonErrorCode.BAD_REQUEST));
        }
        return ResponseEntity.status(503).body(ApiResponse.fail(
                edu.fudan.campus.common.exception.CommonErrorCode.INTERNAL_ERROR, "依赖服务暂不可用"));
    }

    @ExceptionHandler({org.springframework.web.bind.ServletRequestBindingException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.beans.TypeMismatchException.class, IllegalArgumentException.class})
    public ResponseEntity<ApiResponse<Void>> invalid() {
        return handleBusiness(new BusinessException(edu.fudan.campus.common.exception.CommonErrorCode.BAD_REQUEST));
    }

    private int httpStatusOf(int code) {
        return code / 100; // 40900 → 409
    }
}
