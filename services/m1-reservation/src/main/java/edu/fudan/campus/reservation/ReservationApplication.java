package edu.fudan.campus.reservation;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * M1 自习座位预约服务（第一组）。
 *
 * <p>端口 8081，独占数据库 campus_m1；对外经 nginx {@code /api/m1}（前缀剥离）。
 * 需求映射：R1-01~R1-08、RD-01、RD-02、RX-03（见 docs/requirements/README.md）。
 */
@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
@org.springframework.context.annotation.Import(edu.fudan.campus.common.security.CampusConfig.class)
public class ReservationApplication {

    @org.springframework.context.annotation.Bean
    java.time.Clock bookingClock() {
        return java.time.Clock.system(java.time.ZoneId.of("Asia/Shanghai"));
    }

    public static void main(String[] args) {
        SpringApplication.run(ReservationApplication.class, args);
    }
}
