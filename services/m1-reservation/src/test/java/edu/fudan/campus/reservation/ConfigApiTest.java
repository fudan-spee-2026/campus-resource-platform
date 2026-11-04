package edu.fudan.campus.reservation;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统参数接口（任务书"参数可调"）：列表、调整生效、非法输入拒绝。
 */
class ConfigApiTest extends M1ApiTestBase {

    private ResponseEntity<JsonNode> put(String key, String value) {
        return rest.exchange("/admin/configs/" + key, HttpMethod.PUT,
                new HttpEntity<>("{\"value\":\"" + value + "\"}", headers("admin-1")), JsonNode.class);
    }

    @Test
    @DisplayName("参数列表含全部默认键")
    void list_containsSeedKeys() {
        JsonNode data = get("/admin/configs", "admin-1").getBody().get("data");
        assertEquals(6, data.size(), "种子应有 6 个参数");
        String keys = data.toString();
        assertTrue(keys.contains("booking.max-hours"), "缺 booking.max-hours");
        assertTrue(keys.contains("checkin.pre-window-minutes"), "缺 checkin.pre-window-minutes");
    }

    @Test
    @DisplayName("调整参数回读生效")
    void update_persists_andReadable() {
        ResponseEntity<JsonNode> resp = put("booking.max-hours", "3");
        assertEquals(0, code(resp));
        assertEquals("3", resp.getBody().get("data").get("configValue").asText());

        // 复位（基座 @BeforeEach 亦会复位，这里保持用例自身整洁）
        assertEquals(0, code(put("booking.max-hours", "4")));
    }

    @Test
    @DisplayName("未知参数与非整数值均被拒")
    void unknownKeyAndBadValue_rejected() {
        ResponseEntity<JsonNode> unknown = put("no.such.key", "1");
        assertEquals(400, unknown.getStatusCode().value());
        assertEquals(40000, code(unknown), "未知参数应 400");

        ResponseEntity<JsonNode> bad = put("booking.max-hours", "abc");
        assertEquals(400, bad.getStatusCode().value());
        assertEquals(40000, code(bad), "非整数值应 400");
    }
}
