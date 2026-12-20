package edu.fudan.campus.classroom.auth;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

import java.nio.charset.StandardCharsets;

/** New-password rules; never trim or normalize a password before hashing. */
public final class PasswordPolicy {
    private static final int MIN_CODE_POINTS = 12;
    private static final int MAX_UTF8_BYTES = 72;

    private PasswordPolicy() {
    }

    public static void validateNewPassword(String password) {
        if (password == null || password.isBlank()
                || password.codePointCount(0, password.length()) < MIN_CODE_POINTS
                || !canVerify(password)) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST,
                    "密码须至少 12 个字符，且 UTF-8 编码不超过 72 字节");
        }
    }

    // Verification must not reapply a future, stricter minimum to an old hash.
    static boolean canVerify(String password) {
        return password != null
                && StandardCharsets.UTF_8.newEncoder().canEncode(password)
                && password.getBytes(StandardCharsets.UTF_8).length <= MAX_UTF8_BYTES;
    }
}
