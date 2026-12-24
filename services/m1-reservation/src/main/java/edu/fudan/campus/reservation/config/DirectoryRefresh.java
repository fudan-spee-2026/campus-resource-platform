package edu.fudan.campus.reservation.config;

import edu.fudan.campus.reservation.service.RoomProjection;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.*;
import org.springframework.web.servlet.HandlerInterceptor;
import jakarta.servlet.http.*;

@Configuration
public class DirectoryRefresh implements WebMvcConfigurer {
    private final RoomProjection projection;
    public DirectoryRefresh(RoomProjection projection) { this.projection = projection; }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
                if (req.getRequestURI().startsWith("/reservations") && !"POST".equals(req.getMethod())) return true;
                projection.refresh();
                return true;
            }
        }).addPathPatterns("/rooms/**", "/admin/rooms/**", "/stats/rooms", "/reservations/**", "/integration/rooms/**")
                .excludePathPatterns("/reservations/*/checkout");
    }
}
