package edu.fudan.campus.common.security;

/**
 * 验签通过后的登录身份。
 *
 * @param userId      用户 ID（JWT subject，M2 用户表主键）
 * @param role        角色编码（如 STUDENT / ADMIN / MAINTAINER，见 M2 RBAC）
 * @param displayName 显示名（可空）
 */
public record JwtPrincipal(String userId, String role, String displayName) {
}
