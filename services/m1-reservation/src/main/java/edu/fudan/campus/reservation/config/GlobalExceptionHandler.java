package edu.fudan.campus.reservation.config;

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

    private int httpStatusOf(int code) {
        return code / 100; // 40900 → 409
    }
}
