package edu.fudan.campus.common.security;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;

/**
 * JWT 无状态验签组件（RD-04 的 M1/M3 侧）。
 *
 * <p>M2 用 jjwt HS256 签发，M1/M3 用本类验签；共享密钥经环境变量
 * {@code JWT_SHARED_SECRET} 下发，长度须 ≥ 32 字节（HS256 强制要求）。
 * 验签失败统一抛 {@link BusinessException}（UNAUTHORIZED）。
 */
public class JwtVerifier {

    private final SecretKey key;

    public JwtVerifier(String sharedSecret) {
        byte[] bytes = sharedSecret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalArgumentException(
                    "JWT 共享密钥须至少 32 字节（HS256 要求），当前 " + bytes.length + " 字节");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
    }

    /**
     * 验签并解析载荷。
     *
     * @param token 形如 {@code Bearer} 之后 的 JWT 字符串
     * @return 登录身份
     * @throws BusinessException 签名不符、格式非法或已过期
     */
    public JwtPrincipal verify(String token) {
        final Claims claims;
        try {
            claims = Jwts.parser().verifyWith(key).build()
                    .parseSignedClaims(token).getPayload();
        } catch (JwtException | IllegalArgumentException e) {
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED, "无效的登录凭证");
        }
        return new JwtPrincipal(
                claims.getSubject(),
                claims.get("role", String.class),
                claims.get("name", String.class));
    }
}
