package edu.fudan.campus.classroom;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * M2 整教室预约审批服务（第二组），兼平台身份中心。
 *
 * <p>端口 8082，独占数据库 campus_m2；对外经 nginx {@code /api/m2}（前缀剥离），
 * 登录契约 {@code POST /api/auth/login}。唯一 JWT 签发方（HS256）。
 * 需求映射：R2-01~R2-04、RD-03、RD-04、RD-05、RX-01（见 docs/requirements/README.md）。
 */
@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class)
@org.springframework.context.annotation.Import(edu.fudan.campus.common.security.CampusConfig.class)
public class ClassroomApplication {

    public static void main(String[] args) {
        SpringApplication.run(ClassroomApplication.class, args);
    }
}
