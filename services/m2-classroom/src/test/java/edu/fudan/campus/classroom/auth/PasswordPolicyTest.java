package edu.fudan.campus.classroom.auth;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class PasswordPolicyTest {
    @ParameterizedTest
    @MethodSource("invalidPasswords")
    void rejectsInvalidNewPasswordsWithoutDisclosingTheirValue(String password) {
        BusinessException error = assertThrows(BusinessException.class,
                () -> PasswordPolicy.validateNewPassword(password));
        assertEquals(CommonErrorCode.BAD_REQUEST, error.getErrorCode());
        if (password != null && !password.isBlank()) {
            assertFalse(error.getMessage().contains(password));
        }
    }

    static Stream<String> invalidPasswords() {
        return Stream.of(null, "", " ".repeat(12), "x".repeat(11), "x".repeat(73),
                "密".repeat(25), "😀".repeat(6), Character.toString((char) 0xD800).repeat(12));
    }

    @ParameterizedTest
    @MethodSource("validPasswords")
    void countsUnicodeCharactersAndUtf8BytesRatherThanUtf16Length(String password) {
        assertDoesNotThrow(() -> PasswordPolicy.validateNewPassword(password));
    }

    static Stream<String> validPasswords() {
        return Stream.of("x".repeat(12), "x".repeat(72), "密".repeat(12),
                "密".repeat(24), "😀".repeat(12), "😀".repeat(18));
    }
}
