package edu.fudan.campus.classroom.auth;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import edu.fudan.campus.classroom.rbac.*;
import edu.fudan.campus.classroom.user.*;
import edu.fudan.campus.common.exception.*;
import edu.fudan.campus.common.response.ApiResponse;
import edu.fudan.campus.common.security.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static edu.fudan.campus.common.response.ApiResponse.ok;

@RestController
public class IdentityApi {
    private final UserManagementService users;
    private final RoleManagementService roles;
    private final UserAccountMapper accounts;
    private final AuthorizationMapper auth;
    private final IdentityAccess access;
    private final PasswordService passwords;
    private final Tokens tokens;
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate namedDb;

    public IdentityApi(UserManagementService users, RoleManagementService roles, UserAccountMapper accounts,
                       AuthorizationMapper auth, IdentityAccess access, PasswordService passwords, Tokens tokens,
                       JdbcTemplate db) {
        this.users = users;
        this.roles = roles;
        this.accounts = accounts;
        this.auth = auth;
        this.access = access;
        this.passwords = passwords;
        this.tokens = tokens;
        this.db = db;
        this.namedDb = new NamedParameterJdbcTemplate(db);
    }

    @Bean
    ApplicationRunner initialAdmin(@Value("${CAMPUS_ADMIN_PASSWORD:}") String password, TransactionTemplate tx) {
        return args -> {
            if (password.isBlank()) return;
            tx.executeWithoutResult(status -> {
                Long role = db.queryForObject("SELECT id FROM sys_role WHERE code='ADMIN' FOR UPDATE", Long.class);
                if (accounts.selectCount(null) != 0) return;
                db.update("""
                    INSERT INTO sys_user(username,password_hash,display_name,status,created_at,updated_at)
                    VALUES('admin',?,'平台管理员','ACTIVE',NOW(),NOW())
                    """, passwords.hash(password));
                db.update("INSERT INTO sys_user_role(user_id,role_id) VALUES(LAST_INSERT_ID(),?)", role);
            });
        };
    }

    record Login(String username, String password) {}
    record Profile(String username, String password, String displayName, String departmentCode, String email) {}
    record Grants(List<Long> roleIds, List<String> permissionCodes) {}
    record RoleInput(String code, String name, IdentityStatus status) {}
    record UserInfo(String id, String username, String displayName, String departmentCode, String email,
                    IdentityStatus status, List<RoleInfo> roles) {}
    record RoleInfo(String id, String code, String name, String status, List<String> permissions) {}

    @PostMapping("/auth/login")
    public ApiResponse<?> login(@RequestBody Login request, jakarta.servlet.http.HttpServletRequest http) {
        UserAccount u = accounts.selectOne(Wrappers.<UserAccount>lambdaQuery().eq(UserAccount::getUsername, request.username()));
        if (u == null || u.getStatus() != IdentityStatus.ACTIVE || !passwords.matches(request.password(), u.getPasswordHash()))
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED, "用户名或密码错误");
        http.setAttribute("userId",u.getId());
        var permissions = auth.findEffectivePermissionCodes(u.getId());
        var actor = new Actor(u.getId().toString(), u.getDisplayName(), u.getDepartmentCode(), Set.copyOf(permissions));
        return ok(Map.of("accessToken", tokens.user(actor), "expiresIn", Tokens.TTL,
                "identity", Map.of("user", info(u.getId()), "permissions", permissions)));
    }

    private long me() { return Actor.current().userId(); }

    private List<RoleInfo> roleList(Long user) {
        return user == null ? queryRoles("", Map.of())
                : queryRoles("WHERE r.id IN (SELECT role_id FROM sys_user_role WHERE user_id=:user)", Map.of("user", user));
    }

    private List<RoleInfo> queryRoles(String filter, Map<String, ?> params) {
        return namedDb.query("""
            SELECT r.id,r.code,r.name,r.status,GROUP_CONCAT(p.code ORDER BY p.code) AS grants_list
            FROM sys_role r LEFT JOIN sys_role_permission rp ON rp.role_id=r.id
            LEFT JOIN sys_permission p ON p.id=rp.permission_id
            %s
            GROUP BY r.id ORDER BY r.id
            """.formatted(filter), params, (rs, n) -> new RoleInfo(rs.getString(1),rs.getString(2),rs.getString(3),rs.getString(4),
                rs.getString(5) == null ? List.of() : List.of(rs.getString(5).split(","))));
    }

    private UserInfo info(long id) {
        UserAccount u = accounts.selectById(id);
        return new UserInfo(String.valueOf(id),u.getUsername(),u.getDisplayName(),u.getDepartmentCode(),
                u.getEmail(),u.getStatus(),roleList(id));
    }

    record PasswordChange(String oldPassword,String newPassword) {}

    @PutMapping("/auth/password")
    public ApiResponse<?> changePassword(@RequestBody PasswordChange input) {
        users.changeOwnPassword(me(),input.oldPassword(),input.newPassword());
        return ok();
    }

    @PutMapping("/users/{id}/password")
    public ApiResponse<?> resetPassword(@PathVariable long id,@RequestBody PasswordChange input) {
        users.resetPassword(me(),id,input.newPassword());
        return ok();
    }

    @GetMapping("/users")
    public ApiResponse<?> list(@RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="50") int size,
                               @RequestParam(required=false) String keyword, @RequestParam(required=false) IdentityStatus status) {
        var result = users.listUsers(me(), page, size, keyword, status);
        var roleIds = result.records().stream().flatMap(u -> u.roleIds().stream()).distinct().toList();
        Map<Long, RoleInfo> byId = new HashMap<>();
        if (!roleIds.isEmpty()) {
            for (var role : queryRoles("WHERE r.id IN (:ids)", Map.of("ids", roleIds))) {
                byId.put(Long.valueOf(role.id()), role);
            }
        }
        var records = result.records().stream().map(u -> new UserInfo(String.valueOf(u.id()), u.username(),
                u.displayName(), u.departmentCode(), u.email(), u.status(),
                u.roleIds().stream().map(byId::get).filter(Objects::nonNull).toList())).toList();
        return ok(Map.of("records", records, "total", result.total()));
    }

    @PostMapping("/users")
    public ApiResponse<?> create(@RequestBody Profile p) {
        return ok(info(users.createUser(me(),p.username(),p.displayName(),p.departmentCode(),p.email(),p.password()).id()));
    }

    @PatchMapping("/users/{id}")
    public ApiResponse<?> edit(@PathVariable long id, @RequestBody Profile p) {
        return ok(info(users.updateProfile(me(),id,p.displayName(),p.departmentCode(),p.email()).id()));
    }

    @PutMapping("/users/{id}/status")
    public ApiResponse<?> status(@PathVariable long id, @RequestBody RoleInput input) {
        return ok(info(users.setStatus(me(),id,input.status()).id()));
    }

    @PutMapping("/users/{id}/roles")
    public ApiResponse<?> assign(@PathVariable long id, @RequestBody Grants grants) {
        return ok(roles.replaceUserRoles(me(),id,grants.roleIds()));
    }

    @GetMapping("/roles")
    public ApiResponse<?> roles() {
        access.requirePermission(me(),"role:manage");
        return ok(roleList(null));
    }

    @PostMapping("/roles")
    public ApiResponse<?> role(@RequestBody RoleInput input) {
        return ok(roles.createRole(me(),input.code(),input.name()));
    }

    @PutMapping("/roles/{id}")
    public ApiResponse<?> update(@PathVariable long id, @RequestBody RoleInput input) {
        return ok(roles.updateRole(me(),id,input.name(),input.status()));
    }

    @GetMapping("/permissions")
    public ApiResponse<?> permissions() { return ok(roles.listPermissions(me())); }

    @PutMapping("/roles/{id}/permissions")
    public ApiResponse<?> grant(@PathVariable long id, @RequestBody Grants grants) {
        var catalog = roles.listPermissions(me());
        if (grants.permissionCodes() == null) throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        var ids = grants.permissionCodes().stream().map(code -> catalog.stream().filter(p -> p.code().equals(code))
                .findFirst().orElseThrow(() -> new BusinessException(CommonErrorCode.BAD_REQUEST)).id()).toList();
        return ok(roles.replacePermissions(me(),id,ids));
    }

    @GetMapping("/internal/workers")
    public ApiResponse<?> workers() {
        return ok(db.query("""
                SELECT DISTINCT u.id,u.display_name FROM sys_user u
                JOIN sys_user_role ur ON ur.user_id=u.id JOIN sys_role r ON r.id=ur.role_id
                JOIN sys_role_permission rp ON rp.role_id=r.id JOIN sys_permission p ON p.id=rp.permission_id
                WHERE u.status='ACTIVE' AND r.status='ACTIVE' AND p.code='maintenance:work'
                """, (rs,n) -> Map.of("id",rs.getString(1),"displayName",rs.getString(2))));
    }

    @GetMapping("/internal/users/{id}/email")
    public ApiResponse<?> email(@PathVariable long id) {
        return ok(Objects.toString(access.requireActive(id).getEmail(),""));
    }
}
