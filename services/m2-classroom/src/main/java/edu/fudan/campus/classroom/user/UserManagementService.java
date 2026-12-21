package edu.fudan.campus.classroom.user;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.fudan.campus.classroom.auth.*;
import edu.fudan.campus.classroom.auth.IdentityMutationMapper.UserRole;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Private transaction service. No controller/JWT contract; actorId is server supplied. */
@Service
@Transactional(isolation = Isolation.READ_COMMITTED)
public class UserManagementService {
    private final UserAccountMapper users;
    private final IdentityAccess access;
    private final IdentityMutationMapper mutations;
    private final IdentityInput input;
    private final PasswordService passwords;

    public UserManagementService(UserAccountMapper users, IdentityAccess access, IdentityMutationMapper mutations,
                                 IdentityInput input, PasswordService passwords) {
        this.users = users;
        this.access = access;
        this.mutations = mutations;
        this.input = input;
        this.passwords = passwords;
    }

    public UserView createUser(long actorId, String username, String displayName, String department,
                               String email, String password) {
        access.lockWrites();
        access.requirePermission(actorId, "user:manage");
        UserAccount account = new UserAccount();
        account.setUsername(input.username(username));
        account.setDisplayName(input.name(displayName));
        account.setDepartmentCode(input.department(department));
        account.setEmail(input.email(email));
        account.setStatus(IdentityStatus.ACTIVE);
        account.setPasswordHash(passwords.hash(password));
        try {
            users.insert(account);
        } catch (DuplicateKeyException duplicate) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "用户名已存在");
        }
        return view(account);
    }

    public UserView updateProfile(long actorId, long userId, String displayName, String department, String email) {
        access.lockWrites();
        access.requirePermission(actorId, "user:manage");
        access.user(userId);
        String name = input.name(displayName);
        String departmentCode = input.department(department);
        String address = input.email(email);
        // Explicit SET handles clearing nullable values; the entity triggers server timestamp fill.
        users.update(new UserAccount(), Wrappers.<UserAccount>lambdaUpdate().eq(UserAccount::getId, userId)
                .set(UserAccount::getDisplayName, name).set(UserAccount::getDepartmentCode, departmentCode)
                .set(UserAccount::getEmail, address));
        return view(access.user(userId));
    }

    public UserView setStatus(long actorId, long userId, IdentityStatus status) {
        access.lockWrites();
        access.requirePermission(actorId, "user:manage");
        UserAccount target = access.user(userId);
        IdentityStatus desired = input.status(status);
        long before = access.administratorCount();
        target.setStatus(desired);
        users.updateById(target);
        access.preserveAdministrator(before);
        return view(access.user(userId));
    }

    public void changeOwnPassword(long actorId, String oldPassword, String newPassword) {
        access.lockWrites();
        UserAccount actor = access.requireActive(actorId);
        if (!passwords.matches(oldPassword, actor.getPasswordHash())) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "旧密码不正确");
        }
        actor.setPasswordHash(passwords.hash(newPassword));
        users.updateById(actor);
    }

    public void resetPassword(long actorId, long userId, String newPassword) {
        access.lockWrites();
        access.requirePermission(actorId, "user:manage");
        UserAccount target = access.user(userId);
        target.setPasswordHash(passwords.hash(newPassword));
        users.updateById(target);
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public UserView getUser(long actorId, long userId) {
        access.requireActive(actorId);
        if (actorId != userId && !access.hasPermission(actorId, "user:manage")) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "用户不可访问");
        }
        return view(access.user(userId));
    }

    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public UserPage listUsers(long actorId, int page, int size, String keyword, IdentityStatus status) {
        access.requirePermission(actorId, "user:manage");
        input.page(page, size);
        String filter = input.keyword(keyword);
        String state = status == null ? null : status.name();
        var accounts = mutations.pageUsers(filter, state, size, ((long) page - 1) * size);
        Map<Long, List<Long>> roles = accounts.isEmpty() ? Map.of()
                : mutations.userRoles(accounts.stream().map(UserAccount::getId).toList()).stream()
                        .collect(Collectors.groupingBy(UserRole::userId,
                                Collectors.mapping(UserRole::roleId, Collectors.toList())));
        var records = accounts.stream()
                .map(account -> view(account, roles.getOrDefault(account.getId(), List.of()))).toList();
        return new UserPage(records, mutations.countUsers(filter, state), page, size);
    }

    private UserView view(UserAccount account) {
        return view(account, mutations.roleIds(account.getId()));
    }

    private UserView view(UserAccount account, List<Long> roleIds) {
        return new UserView(account.getId(), account.getUsername(), account.getDisplayName(),
                account.getDepartmentCode(), account.getEmail(), account.getStatus(),
                account.getCreatedAt(), account.getUpdatedAt(), roleIds);
    }

    /** Intentionally has no password/hash. Public DTO conversion belongs to the G02 phase. */
    public record UserView(long id, String username, String displayName, String departmentCode, String email,
                           IdentityStatus status, LocalDateTime createdAt, LocalDateTime updatedAt, List<Long> roleIds) {
        public UserView { roleIds = List.copyOf(roleIds); }
    }

    public record UserPage(List<UserView> records, long total, int page, int size) {
        public UserPage { records = List.copyOf(records); }
    }
}
