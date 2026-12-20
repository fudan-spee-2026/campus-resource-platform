package edu.fudan.campus.reservation;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

/**
 * M1 接口测试基座：真实 MySQL（Testcontainers，本地已有 mysql:8.4 镜像）+
 * 真实 HTTP（RANDOM_PORT + TestRestTemplate），Flyway 全量重放。
 *
 * <p>每个测试前清空业务表并把系统参数复位到默认值，用例之间互不影响。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class M1ApiTestBase {

    /** 整个 JVM 共享一个容器（静态初始化一次，各测试类复用）。 */
    static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>(DockerImageName.parse("mysql:8.4"))
                    .withDatabaseName("campus_m1")
                    .withUsername("campus")
                    .withPassword("campus123");

    static {
        MYSQL.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("campus.jwt.shared-secret", () -> SECRET);
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    protected edu.fudan.campus.reservation.service.DirectoryClient directory;
    private static final String SECRET = java.util.UUID.randomUUID().toString();
    @Autowired
    protected TestRestTemplate rest;
    @Autowired
    protected JdbcTemplate jdbc;

    private static final List<String> TRUNCATE_TABLES = List.of(
            "booking", "seat_occupation", "violation", "checkin_code", "notification_outbox",
            "room_allocation_fact", "room_allocation_command", "room_block_seat_snapshot",
            "repair_off_shelf", "seat", "room", "audit_log");

    @BeforeEach
    void resetData() {
        var catalog = new java.util.ArrayList<edu.fudan.campus.common.space.Space>();
        org.mockito.Mockito.when(directory.load(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> List.copyOf(catalog));
        org.mockito.Mockito.when(directory.save(org.mockito.ArgumentMatchers.any())).thenAnswer(inv -> {
            edu.fudan.campus.common.space.Space s = inv.getArgument(0);
            if (s.id() == null && catalog.stream().anyMatch(r -> r.name().equals(s.name())))
                throw new edu.fudan.campus.common.exception.BusinessException(
                        edu.fudan.campus.common.exception.CommonErrorCode.CONFLICT);
            long id = s.id() == null ? catalog.size()+1 : s.id();
            var saved = new edu.fudan.campus.common.space.Space(id, s.name(), s.building(), s.department(),
                    s.openTime(), s.closeTime(), s.status(), s.version()+1);
            catalog.removeIf(r -> r.id() == id);
            catalog.add(saved);
            return saved;
        });
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 0");
        TRUNCATE_TABLES.forEach(t -> jdbc.execute("TRUNCATE TABLE " + t));
        jdbc.execute("SET FOREIGN_KEY_CHECKS = 1");
        // 系统参数复位（部分用例会调整，避免相互污染）
        jdbc.batchUpdate(
                "INSERT INTO system_config(config_key, config_value, description) "
                        + "VALUES (?, ?, '') ON DUPLICATE KEY UPDATE config_value = VALUES(config_value)",
                List.of(
                        new Object[]{"booking.max-hours", "4"},
                        new Object[]{"remind.before-start-minutes", "15"},
                        new Object[]{"remind.after-start-minutes", "10"},
                        new Object[]{"noshow.cancel-after-minutes", "15"},
                        new Object[]{"checkin.code-rotate-seconds", "300"},
                        new Object[]{"checkin.pre-window-minutes", "60"}));
    }

    // ---------- HTTP 辅助 ----------

    protected HttpHeaders headers(String userId) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        if (userId != null) {
            var permissions = userId.startsWith("admin") ? java.util.Set.of("room:manage", "seat:manage",
                    "config:manage", "reservation:read:all") : java.util.Set.<String>of();
            h.setBearerAuth(userId.startsWith("svc-")
                    ? new edu.fudan.campus.common.security.Tokens(SECRET, userId.substring(4)).internal("m1")
                    : new edu.fudan.campus.common.security.Tokens(SECRET, "m2").user(
                            new edu.fudan.campus.common.security.Actor(userId, userId, "SPEE", permissions)));
        }
        return h;
    }

    protected ResponseEntity<JsonNode> post(String path, String userId, String json) {
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(json, headers(userId)), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> get(String path, String userId) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers(userId)), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> patch(String path, String userId, String json) {
        return rest.exchange(path, HttpMethod.PATCH, new HttpEntity<>(json, headers(userId)), JsonNode.class);
    }

    protected ResponseEntity<JsonNode> delete(String path, String userId) {
        return rest.exchange(path, HttpMethod.DELETE, new HttpEntity<>(headers(userId)), JsonNode.class);
    }

    // ---------- 业务辅助 ----------

    /** 建教室并返回 id。close 传 "00:00:00" 表示当日 24:00（A02）。 */
    protected long createRoom(String name, String open, String close) {
        ResponseEntity<JsonNode> resp = post("/rooms", "admin-1", """
                {"name":"%s","building":"TB","openTime":"%s","closeTime":"%s"}""".formatted(name, open, close));
        if (!resp.getStatusCode().is2xxSuccessful()) {
            throw new IllegalStateException("建教室失败: " + resp.getBody());
        }
        return resp.getBody().get("data").get("id").asLong();
    }

    protected long addSeat(long roomId, String seatNo, boolean hasPower) {
        ResponseEntity<JsonNode> resp = post("/admin/rooms/%d/seats".formatted(roomId), "admin-1",
                """
                        {"seats":[{"seatNo":"%s","hasPower":%b}]}""".formatted(seatNo, hasPower));
        return resp.getBody().get("data").get(0).get("id").asLong();
    }

    protected ResponseEntity<JsonNode> book(String userId, long seatId, String date, int startHour, int endHour) {
        return post("/reservations", userId,
               ("{\"seatId\":%d,\"date\":\"%s\",\"startHour\":%d,\"endHour\":%d}"
                        .formatted(seatId, date, startHour, endHour)));
    }

    protected int code(ResponseEntity<JsonNode> resp) {
        return resp.getBody().get("code").asInt();
    }
}
