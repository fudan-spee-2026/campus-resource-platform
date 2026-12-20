package edu.fudan.campus.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.common.response.ApiResponse;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.*;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

import static edu.fudan.campus.common.exception.CommonErrorCode.*;

@Configuration
@Import(GlobalExceptionHandler.class)
public class CampusConfig {
    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(name="campus.jobs", matchIfMissing=true)
    static class Jobs {}

    @Bean
    Tokens tokens(@Value("${campus.jwt.shared-secret}") String secret, @Value("${spring.application.name}") String name) {
        return new Tokens(secret, name.substring(0, 2));
    }

    @Bean
    CampusHttp campusHttp(Tokens tokens, org.springframework.core.env.Environment env) {
        return new CampusHttp(tokens, env);
    }

    @Bean
    @ConditionalOnWebApplication
    SecurityFilterChain security(HttpSecurity http, Tokens tokens, ObjectMapper json, JdbcTemplate jdbc) throws Exception {
        http.csrf(c -> c.disable()).requestCache(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(e -> e.authenticationEntryPoint((req, res, ex) -> error(res, json, 401))
                    .accessDeniedHandler((req, res, ex) -> error(res, json, 403)))
            .authorizeHttpRequests(a -> a
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.POST, "/auth/login").permitAll()
                .requestMatchers(HttpMethod.GET, "/rooms", "/rooms/*/seats").permitAll()
                .requestMatchers("/integration/rooms/off-shelf").hasAuthority("svc-m3")
                .requestMatchers("/integration/**").hasAuthority("svc-m2")
                .requestMatchers("/internal/notifications").hasAnyAuthority("svc-m1","svc-m2")
                .requestMatchers("/internal/workers", "/internal/users/**").hasAuthority("svc-m3")
                .requestMatchers(HttpMethod.GET, "/internal/spaces").hasAnyAuthority("svc-m1","svc-m3")
                .requestMatchers("/internal/spaces/**").hasAuthority("svc-m1")
                .requestMatchers("/internal/**").denyAll()
                .requestMatchers("/admin/rooms/*/seats", "/admin/seats/**").hasAuthority("seat:manage")
                .requestMatchers(HttpMethod.GET, "/admin/rooms").hasAnyAuthority("room:manage","seat:manage")
                .requestMatchers("/admin/rooms/**", "/rooms", "/rooms/*/checkin-code").hasAuthority("room:manage")
                .requestMatchers("/admin/configs/**").hasAuthority("config:manage")
                .requestMatchers("/stats/**").hasAuthority("reservation:read:all")
                .anyRequest().hasAuthority("USER"))
            .addFilterBefore(new OncePerRequestFilter() {
                @Override
                protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                        throws IOException, ServletException {
                    if ("GET".equals(req.getMethod())) {
                        authenticate(req, res, chain);
                        return;
                    }
                    var response = new org.springframework.web.util.ContentCachingResponseWrapper(res);
                    try {
                        authenticate(req, response, chain);
                    } catch (ServletException | IOException | RuntimeException failure) {
                        response.setStatus(500);
                        throw failure;
                    } finally {
                        audit(req, response, jdbc);
                    }
                    response.copyBodyToResponse();
                }

                private void authenticate(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                        throws ServletException, IOException {
                    String header = req.getHeader("Authorization");
                    if (header != null && header.startsWith("Bearer ")) {
                        Actor actor;
                        try { actor = tokens.parse(header.substring(7)); }
                        catch (JwtException | IllegalArgumentException ex) {
                            error(res, json, 401);
                            return;
                        }
                        var authorities = new java.util.ArrayList<>(actor.permissions().stream()
                                .map(SimpleGrantedAuthority::new).toList());
                        if (!actor.id().startsWith("svc-"))
                            authorities.add(new SimpleGrantedAuthority("USER"));
                        SecurityContextHolder.getContext().setAuthentication(
                                UsernamePasswordAuthenticationToken.authenticated(actor, null, authorities));
                        req.setAttribute("userId", actor.id());
                    }
                    chain.doFilter(req, res);
                }
            }, AnonymousAuthenticationFilter.class);
        return http.build();
    }

    private static void error(HttpServletResponse response, ObjectMapper json, int status) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        json.writeValue(response.getOutputStream(), ApiResponse.fail(status == 401 ? UNAUTHORIZED : FORBIDDEN));
    }

    private static void audit(HttpServletRequest req, HttpServletResponse res, JdbcTemplate jdbc) {
        Object route = req.getAttribute("org.springframework.web.servlet.HandlerMapping.bestMatchingPattern");
        Object actor = req.getAttribute("userId");
        String resource = route == null ? "ACCESS_DENIED" : route.toString();
        String ids = req.getRequestURI().replaceAll("[^0-9/]", "").replaceAll("/+", "/");
        try {
            jdbc.update("""
                INSERT INTO audit_log(operator_id, action, resource_type, detail)
                VALUES(?,?,?,JSON_OBJECT('status', ?, 'ids', ?))
                """, actor == null ? "anonymous" : actor, req.getMethod(),
                resource.substring(0, Math.min(resource.length(),64)), res.getStatus(), ids);
        } catch (org.springframework.dao.DataAccessException ex) {
            org.slf4j.LoggerFactory.getLogger(CampusConfig.class).warn("审计写入失败，接口 {}", resource);
        }
    }
}
