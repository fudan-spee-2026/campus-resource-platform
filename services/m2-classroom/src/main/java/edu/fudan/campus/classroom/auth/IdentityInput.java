package edu.fudan.campus.classroom.auth;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Private validation, not a public DTO or M1/M3 permission catalog. */
@Component
public class IdentityInput {
    public static final Set<String> HUMAN_PERMISSIONS = Set.of("user:manage", "role:manage", "permission:read",
            "classroom:apply", "classroom:read:all", "classroom:approve:l1", "classroom:approve:l2",
            "classroom:integration:retry",
            "room:manage",
            "seat:manage",
            "reservation:read:all",
            "config:manage",
            "maintenance:read:all",
            "maintenance:dispatch",
            "maintenance:report",
            "maintenance:read:self",
            "maintenance:accept",
            "maintenance:evaluate",
            "maintenance:work",
            "maintenance:read:assigned");
    private final Validator validator;

    public IdentityInput(Validator validator) {
        this.validator = validator;
    }

    public String username(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_.-]{3,64}")) {
            throw bad("用户名格式不合法");
        }
        return value;
    }

    public String roleCode(String value) {
        if (value == null || !value.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw bad("角色编码格式不合法");
        }
        return value;
    }

    public String name(String value) {
        if (value == null || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw bad("名称须为合法文本");
        }
        String normalized = value.strip();
        if (normalized.isBlank() || normalized.codePointCount(0, normalized.length()) > 100) {
            throw bad("名称须为 1 至 100 个字符");
        }
        return normalized;
    }

    public String department(String value) {
        if (value != null && !value.matches("[A-Z0-9_一-龥-]{1,64}")) {
            throw bad("院系编码格式不合法");
        }
        return value;
    }

    public String email(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.strip();
        if (normalized.isBlank() || !validator.validate(new EmailValue(normalized)).isEmpty()) {
            throw bad("邮箱格式不合法");
        }
        return normalized;
    }

    public List<Long> references(List<Long> values) {
        if (values == null || values.size() > 100) {
            throw bad("关联列表须提供且不得超过 100 项");
        }
        List<Long> copy = new ArrayList<>(values);
        if (copy.stream().anyMatch(id -> id == null || id <= 0) || new HashSet<>(copy).size() != copy.size()) {
            throw bad("关联 ID 不合法或重复");
        }
        return List.copyOf(copy);
    }

    public void page(int page, int size) {
        if (page < 1 || size < 1 || size > 100) {
            throw bad("分页参数不合法");
        }
    }

    public String keyword(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(value)
                || value.codePointCount(0, value.length()) > 100) {
            throw bad("筛选文本不合法");
        }
        return value.strip();
    }

    public IdentityStatus status(IdentityStatus value) {
        if (value == null) {
            throw bad("须指定有效状态");
        }
        return value;
    }

    private record EmailValue(@Email @Size(max = 254) String value) { }

    private static BusinessException bad(String message) {
        return new BusinessException(CommonErrorCode.BAD_REQUEST, message);
    }
}
