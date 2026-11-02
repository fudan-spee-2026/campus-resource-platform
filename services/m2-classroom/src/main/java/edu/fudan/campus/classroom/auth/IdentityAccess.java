package edu.fudan.campus.classroom.auth;

import edu.fudan.campus.classroom.rbac.AuthorizationMapper;
import edu.fudan.campus.classroom.user.UserAccount;
import edu.fudan.campus.classroom.user.UserAccountMapper;
import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;

/** Current database authority. actorId must later come from the trusted authentication layer. */
@Component
public class IdentityAccess {
    private final UserAccountMapper users;
    private final AuthorizationMapper authorization;
    private final IdentityMutationMapper mutations;

    public IdentityAccess(UserAccountMapper users, AuthorizationMapper authorization, IdentityMutationMapper mutations) {
        this.users = users;
        this.authorization = authorization;
        this.mutations = mutations;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockWrites() {
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Integer.valueOf(Connection.TRANSACTION_READ_COMMITTED).equals(
                        TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())) {
            throw new IllegalStateException("Identity writes require a READ_COMMITTED write transaction");
        }
        if (mutations.lockManagementCatalog() == null) {
            throw new IllegalStateException("Required M2 permission catalog row is missing");
        }
    }

    public UserAccount requireActive(long actorId) {
        UserAccount actor = actorId > 0 ? users.selectById(actorId) : null;
        if (actor == null || actor.getStatus() != IdentityStatus.ACTIVE) {
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED, "账号无效或已停用");
        }
        return actor;
    }

    public UserAccount requirePermission(long actorId, String permission) {
        UserAccount actor = requireActive(actorId);
        if (!authorization.findEffectivePermissionCodes(actorId).contains(permission)) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN, "无权执行该操作");
        }
        return actor;
    }

    public boolean hasPermission(long actorId, String permission) {
        requireActive(actorId);
        return authorization.findEffectivePermissionCodes(actorId).contains(permission);
    }

    public UserAccount user(long userId) {
        if (userId <= 0) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST, "用户 ID 不合法");
        }
        UserAccount user = users.selectById(userId);
        if (user == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    public long administratorCount() {
        return mutations.countAdministrators();
    }

    public void preserveAdministrator(long previousCount) {
        if (previousCount > 0 && mutations.countAdministrators() == 0) {
            throw new BusinessException(CommonErrorCode.CONFLICT, "不能移除最后一名有效管理员");
        }
    }
}
