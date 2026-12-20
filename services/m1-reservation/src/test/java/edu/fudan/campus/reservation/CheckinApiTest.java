package edu.fudan.campus.reservation;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态签到（R1-03）。时间敏感用例通过把提前/违约窗口参数调大（1440 分钟）
 * 实现与真实时钟解耦——任意时刻运行均确定。
 */
class CheckinApiTest extends M1ApiTestBase {

    @org.springframework.beans.factory.annotation.Autowired
    edu.fudan.campus.reservation.service.BookingJobs jobs;

    private void setWindow(String preWindow, String noshow) {
        putConfig("checkin.pre-window-minutes", preWindow);
        putConfig("noshow.cancel-after-minutes", noshow);
    }

    private void putConfig(String key, String value) {
        rest.exchange("/admin/configs/" + key, org.springframework.http.HttpMethod.PUT,
                new org.springframework.http.HttpEntity<>("{\"value\":\"" + value + "\"}",
                        headers("admin-1")), JsonNode.class);
    }

    @Test
    @DisplayName("大屏可取到六位签到码")
    void currentCode_isSixDigits() {
        long room = createRoom("CK-1", "08:00:00", "22:00:00");
        ResponseEntity<JsonNode> resp = get("/rooms/" + room + "/checkin-code", "admin-1");
        assertEquals(200, resp.getStatusCode().value());
        String codeValue = resp.getBody().get("data").get("code").asText();
        assertEquals(6, codeValue.length(), "签到码应为 6 位数字");
        assertTrue(codeValue.chars().allMatch(Character::isDigit));
    }

    @Test
    @DisplayName("有效码签到成功_状态转已签到")
    void validCode_checkinSucceeds() {
        setWindow("1440", "1440"); // 窗口放大到 24h，签到结果与真实时钟解耦
        long room = createRoom("CK-2", "00:00:00", "00:00:00"); // 24h 开放
        long seat = addSeat(room, "S1", false);
        int hour = 0; // 今天任意整点都在 24h 窗口内
        assertEquals(201, book("stu-1", seat, LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString(), hour, hour + 1)
                .getStatusCode().value());

        String codeValue = get("/rooms/" + room + "/checkin-code", "admin-1")
                .getBody().get("data").get("code").asText();

        var tomorrow = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).atStartOfDay();
        jdbc.update("UPDATE checkin_code SET valid_from = ?, valid_to = ? WHERE room_id = ?",
                tomorrow.minusDays(3), tomorrow.minusDays(2), room);
        assertEquals(400, post("/checkins", "stu-1", "{\"code\":\"" + codeValue + "\"}").getStatusCode().value());
        codeValue = get("/rooms/" + room + "/checkin-code", "admin-1").getBody().at("/data/code").asText();
        ResponseEntity<JsonNode> checkin = post("/checkins", "stu-1", "{\"code\":\"" + codeValue + "\"}");
        assertEquals(0, code(checkin));
        assertEquals(1, checkin.getBody().get("data").get("status").asInt(), "应转为已签到");
        org.junit.jupiter.api.Assertions.assertFalse(
                checkin.getBody().get("data").get("checkinTime").isNull(),
                "签到时间不应为空（bug③ 回归）");
        jobs.scanAt(tomorrow.minusMinutes(15));
        jobs.scanAt(tomorrow.plusMinutes(10));
        jobs.scanAt(tomorrow.plusDays(1));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM notification_outbox", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM violation", Integer.class));
    }

    @Test
    @DisplayName("错误签到码被拒")
    void wrongCode_rejected() {
        long room = createRoom("CK-3", "08:00:00", "22:00:00");
        get("/rooms/" + room + "/checkin-code", "admin-1"); // 教室有码即可

        ResponseEntity<JsonNode> resp = post("/checkins", "stu-1", "{\"code\":\"000000\"}");
        assertEquals(400, resp.getStatusCode().value());
        assertEquals(40000, code(resp));
    }

    @Test
    @DisplayName("窗口外预约签到无匹配")
    void outsideWindow_noMatchingBooking() {
        setWindow("0", "0"); // 窗口清零：任何预约都不满足 [start-0, start+0)
        long room = createRoom("CK-4", "00:00:00", "00:00:00");
        long seat = addSeat(room, "S1", false);
        int hour = 0;
        book("stu-1", seat, LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString(), hour, hour + 1);

        String codeValue = get("/rooms/" + room + "/checkin-code", "admin-1")
                .getBody().get("data").get("code").asText();

        ResponseEntity<JsonNode> resp = post("/checkins", "stu-1", "{\"code\":\"" + codeValue + "\"}");
        assertEquals(404, resp.getStatusCode().value());
    }

    @Test
    @DisplayName("不存在的教室取码被拒")
    void unknownRoom_returns404() {
        assertEquals(404, get("/rooms/999999/checkin-code", "admin-1").getStatusCode().value());
    }
}
