package edu.fudan.campus.common.security;

import edu.fudan.campus.common.exception.BusinessException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtVerifierTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef"; // 32 字节
    private static final String OTHER_SECRET = "fedcba9876543210fedcba9876543210";

    private final SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
    private final JwtVerifier verifier = new JwtVerifier(SECRET);

    private String signed(long ttlMillis) {
        return Jwts.builder()
                .subject("u123")
                .claim("role", "STUDENT")
                .claim("name", "张三")
                .expiration(new Date(System.currentTimeMillis() + ttlMillis))
                .signWith(key)
                .compact();
    }

    @Test
    void verifiesValidTokenAndMapsClaims() {
        JwtPrincipal principal = verifier.verify(signed(60_000));

        assertEquals("u123", principal.userId());
        assertEquals("STUDENT", principal.role());
        assertEquals("张三", principal.displayName());
    }

    @Test
    void rejectsTokenSignedWithDifferentSecret() {
        String foreign = Jwts.builder()
                .subject("u123")
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(OTHER_SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertThrows(BusinessException.class, () -> verifier.verify(foreign));
    }

    @Test
    void rejectsTamperedToken() {
        String token = signed(60_000);
        String tampered = token.substring(0, token.length() - 2) + "xy";

        assertThrows(BusinessException.class, () -> verifier.verify(tampered));
    }

    @Test
    void rejectsExpiredToken() {
        assertThrows(BusinessException.class, () -> verifier.verify(signed(-1_000)));
    }

    @Test
    void rejectsGarbageInput() {
        assertThrows(BusinessException.class, () -> verifier.verify("not-a-jwt"));
        assertThrows(BusinessException.class, () -> verifier.verify(""));
    }

    @Test
    void constructorRejectsSecretShorterThan32Bytes() {
        assertThrows(IllegalArgumentException.class, () -> new JwtVerifier("short"));
    }
}
