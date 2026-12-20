package edu.fudan.campus.common.security;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.Set;

public record Actor(String id, String name, String department, Set<String> permissions) {
    public static Actor current() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Actor actor) return actor;
        return new Actor("", "", "", Set.of());
    }

    public long userId() { return Long.parseLong(id); }
    public boolean has(String permission) { return permissions.contains(permission); }

    public void require(String permission) {
        if (!has(permission)) throw new BusinessException(CommonErrorCode.FORBIDDEN);
    }

    public boolean canBook(String departmentCode) {
        return departmentCode == null || departmentCode.isBlank() || departmentCode.equals(department);
    }
}
