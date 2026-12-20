package edu.fudan.campus.classroom.rbac;

import edu.fudan.campus.classroom.auth.*;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Private role configuration, serialized with account mutations by the same database lock. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class RoleManagementService {
    private final RoleMapper roles;
    private final PermissionMapper permissions;
    private final IdentityMutationMapper mutations;
    private final IdentityAccess access;
    private final IdentityInput input;

    public RoleManagementService(RoleMapper roles, PermissionMapper permissions, IdentityMutationMapper mutations,
                                 IdentityAccess access, IdentityInput input) {
        this.roles = roles;
        this.permissions = permissions;
        this.mutations = mutations;
        this.access = access;
        this.input = input;
    }

    public RoleView createRole(long actorId, String code, String name) {
        access.lockWrites();
        access.requirePermission(actorId, "role:manage");
        Role role = new Role();
        role.setCode(input.roleCode(code));
        role.setName(input.name(name));
        role.setStatus(IdentityStatus.ACTIVE);
        try {
            roles.insert(role);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "角色编码已存在");
        }
        return view(role);
    }

    public RoleView updateRole(long actorId, long roleId, String name, IdentityStatus status) {
        access.lockWrites();
        access.requirePermission(actorId, "role:manage");
        Role role = role(roleId);
        String label = input.name(name);
        IdentityStatus state = input.status(status);
        long before = access.administratorCount();
        role.setName(label);
        role.setStatus(state);
        roles.updateById(role);
        access.preserveAdministrator(before);
        return view(role(roleId));
    }

    public RoleView replacePermissions(long actorId, long roleId, List<Long> permissionIds) {
        access.lockWrites();
        access.requirePermission(actorId, "role:manage");
        role(roleId);
        List<Long> desired = input.references(permissionIds);
        for (Long id : desired) {
            Permission permission = permissions.selectById(id);
            if (permission == null || !IdentityInput.HUMAN_PERMISSIONS.contains(permission.getCode())) {
                throw new BusinessException(CommonErrorCode.BAD_REQUEST, "权限不存在或不属于已登记的人类权限");
            }
        }
        long before = access.administratorCount();
        mutations.deleteRolePermissions(roleId);
        for (Long id : desired) {
            mutations.insertRolePermission(roleId, id);
        }
        access.preserveAdministrator(before);
        return view(role(roleId));
    }

    public List<Long> replaceUserRoles(long actorId, long userId, List<Long> roleIds) {
        access.lockWrites();
        access.requirePermission(actorId, "role:manage");
        access.user(userId);
        List<Long> desired = input.references(roleIds);
        for (Long id : desired) {
            role(id);
        }
        long before = access.administratorCount();
        mutations.deleteUserRoles(userId);
        for (Long id : desired) {
            mutations.insertUserRole(userId, id);
        }
        access.preserveAdministrator(before);
        return mutations.roleIds(userId);
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public RolePage listRoles(long actorId, int page, int size, String keyword) {
        access.requirePermission(actorId, "role:manage");
        input.page(page, size);
        String filter = input.keyword(keyword);
        List<RoleView> records = mutations.pageRoles(filter, size, ((long) page - 1) * size)
                .stream().map(this::view).toList();
        return new RolePage(records, mutations.countRoles(filter), page, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public List<PermissionView> listPermissions(long actorId) {
        access.requirePermission(actorId, "permission:read");
        return permissions.selectList(null).stream()
                .filter(p -> IdentityInput.HUMAN_PERMISSIONS.contains(p.getCode()))
                .sorted(java.util.Comparator.comparing(Permission::getCode))
                .map(p -> new PermissionView(p.getId(), p.getCode(), p.getName(), p.getModule())).toList();
    }

    private Role role(long id) {
        if (id <= 0) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "角色 ID 不合法");
        }
        Role role = roles.selectById(id);
        if (role == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "角色不存在");
        }
        return role;
    }

    private RoleView view(Role role) {
        return new RoleView(role.getId(), role.getCode(), role.getName(), role.getStatus(),
                mutations.permissionIds(role.getId()));
    }

    public record RoleView(long id, String code, String name, IdentityStatus status, List<Long> permissionIds) {
        public RoleView { permissionIds = List.copyOf(permissionIds); }
    }

    public record RolePage(List<RoleView> records, long total, int page, int size) {
        public RolePage { records = List.copyOf(records); }
    }

    public record PermissionView(long id, String code, String name, String module) { }
}
