package edu.fudan.campus.maintenance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * M3 物业报修服务（第三组），兼平台通知中心。
 *
 * <p>端口 8083，独占数据库 campus_m3；对外经 nginx {@code /api/m3}（前缀剥离）。
 * 需求映射：R3-01~R3-04、RD-06、RX-02（见 docs/requirements/README.md）。
 */
@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
@org.springframework.context.annotation.Import(edu.fudan.campus.common.security.CampusConfig.class)
public class MaintenanceApplication {

    public static void main(String[] args) {
        SpringApplication.run(MaintenanceApplication.class, args);
    }
}
