package edu.fudan.campus.common.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

public class Tokens {
    public static final int TTL = 900;
    private final SecretKey key;
    private final String service;

    public Tokens(String secret, String service) {
        key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.service = service;
    }

    public String user(Actor actor) {
        if (!service.equals("m2")) throw new IllegalStateException();
        return Jwts.builder().issuer("m2").subject(actor.id()).audience().add("campus").and()
                .claim("name", actor.name()).claim("department", actor.department())
                .claim("permissions", actor.permissions()).expiration(Date.from(Instant.now().plusSeconds(TTL)))
                .signWith(key, Jwts.SIG.HS256).compact();
    }

    public String internal(String target) {
        return Jwts.builder().issuer(service).subject("svc-" + service).audience().add(target).and()
                .expiration(Date.from(Instant.now().plusSeconds(60))).signWith(key, Jwts.SIG.HS256).compact();
    }

    Actor parse(String token) {
        var claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        String id = claims.getSubject();
        if (id == null || id.isBlank() || claims.getExpiration() == null) throw new IllegalArgumentException();
        if (Set.of(service).equals(claims.getAudience()) && id.equals("svc-" + claims.getIssuer())) {
            return new Actor(id, "", "", Set.of(id));
        }
        if (!Set.of("campus").equals(claims.getAudience()) || !"m2".equals(claims.getIssuer()))
            throw new IllegalArgumentException();
        Set<String> grants = new HashSet<>();
        if (!(claims.get("permissions") instanceof List<?> codes)) throw new IllegalArgumentException();
        for (Object code : codes) {
            if (!(code instanceof String value) || value.startsWith("svc-")) throw new IllegalArgumentException();
            grants.add(value);
        }
        return new Actor(id, claims.get("name", String.class), claims.get("department", String.class), Set.copyOf(grants));
    }
}
