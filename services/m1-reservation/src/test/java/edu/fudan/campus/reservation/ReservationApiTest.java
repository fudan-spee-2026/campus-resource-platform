package edu.fudan.campus.reservation;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 个人预约（R1-02 冲突检测 / R1-06 历史与再次预约 / 参数可调）。
 */
class ReservationApiTest extends M1ApiTestBase {

    private final String tomorrow = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();

    private long seat() {
        long room = createRoom("RB-" + System.nanoTime(), "08:00:00", "22:00:00");
        return addSeat(room, "S1", true);
    }

    @Test
    @DisplayName("正常创建返回201")
    void create_returns201() {
        long seatId = seat();
        ResponseEntity<JsonNode> resp = book("stu-1", seatId, tomorrow, 10, 12);
        assertEquals(201, resp.getStatusCode().value());
        assertEquals(0, code(resp));
        JsonNode data = resp.getBody().get("data");
        assertEquals(0, data.get("status").asInt(), "新建应为待签到");
        org.junit.jupiter.api.Assertions.assertFalse(data.get("createdAt").isNull(),
                "创建时间不应为空（bug③ 回归）");
    }

    @Test
    @DisplayName("同时段与交叠时段均冲突_不交叠可约")
    void overlap_conflict_disjoint_ok() {
        long seatId = seat();
        assertEquals(201, book("stu-1", seatId, tomorrow, 10, 12).getStatusCode().value());

        assertEquals(409, book("stu-1", seatId, tomorrow, 10, 12).getStatusCode().value());
        assertEquals(40901, code(book("stu-2", seatId, tomorrow, 11, 13)), "交叠时段应 40901");

        assertEquals(201, book("stu-2", seatId, tomorrow, 14, 16).getStatusCode().value(),
                "不交叠时段应可约");
    }

    @Test
    @DisplayName("同人同日不能占多个座位，跨教室也校验，允许相邻时段和他人预约")
    void userOverlapAcrossSeatsAndRooms() {
        long room = createRoom("A", "08:00", "22:00");
        long first = addSeat(room, "S1", true);
        long second = addSeat(room, "S2", false);
        long otherRoom = seat();
        assertEquals(201, book("stu-1", first, tomorrow, 10, 12).getStatusCode().value());

        var sameRoom = book("stu-1", second, tomorrow, 10, 12);
        assertEquals(409, sameRoom.getStatusCode().value());
        assertEquals(40901, code(sameRoom));
        assertEquals(409, book("stu-1", otherRoom, tomorrow, 9, 11).getStatusCode().value());
        assertEquals(409, book("stu-1", otherRoom, tomorrow, 11, 13).getStatusCode().value());
        assertEquals(1, get("/reservations", "stu-1").getBody().path("data").size());
        assertEquals(201, book("stu-1", otherRoom, tomorrow, 8, 10).getStatusCode().value());
        assertEquals(201, book("stu-1", second, tomorrow, 12, 13).getStatusCode().value());
        assertEquals(201, book("stu-2", second, tomorrow, 10, 12).getStatusCode().value());
    }

    @Test
    @DisplayName("再次预约检查新日期上的本人冲突，取消后可原时段换座")
    void repeatChecksTargetDateAndCancellationReleasesUserHours() {
        long first = seat(), second = seat();
        long origin = book("stu-1", first, tomorrow, 10, 12).getBody().at("/data/id").asLong();
        String target = LocalDate.parse(tomorrow).plusDays(1).toString();
        long existing = book("stu-1", second, target, 11, 12).getBody().at("/data/id").asLong();
        String path = "/reservations/" + origin + "/repeat";
        String body = "{\"date\":\"" + target + "\"}";
        assertEquals(409, post(path, "stu-1", body).getStatusCode().value());
        assertEquals(200, delete("/reservations/" + existing, "stu-1").getStatusCode().value());
        assertEquals(201, post(path, "stu-1", body).getStatusCode().value());
    }

    @Test
    @DisplayName("升级前的待签到和已签到预约仍阻止同人重复占座")
    void existingBookingsWithoutUserOnOccupationStillBlockNewOnes() {
        long first = seat(), second = seat();
        assertEquals(201, book("stu-1", first, tomorrow, 10, 12).getStatusCode().value());
        // 模拟 V6 前的小时格，唯一键不能替代对原预约单的检查。
        assertEquals(2, jdbc.update("UPDATE seat_occupation SET user_id=NULL WHERE user_id='stu-1'"));
        assertEquals(409, book("stu-1", second, tomorrow, 10, 11).getStatusCode().value());
        jdbc.update("UPDATE booking SET status=1 WHERE user_id='stu-1'");
        assertEquals(409, book("stu-1", second, tomorrow, 11, 12).getStatusCode().value());
    }

    @Test
    @DisplayName("单次上限四小时_参数调整立即生效")
    void maxHours_enforced_andAdjustable() {
        long seatId = seat();
        ResponseEntity<JsonNode> tooLong = book("stu-1", seatId, tomorrow, 9, 14);
        assertEquals(400, tooLong.getStatusCode().value());

        // 调到 2 小时后，3 小时被拒
        put("/admin/configs/booking.max-hours", "admin-1", "{\"value\":\"2\"}");
        assertEquals(400, book("stu-1", seatId, tomorrow, 9, 12).getStatusCode().value());
        // 复位后恢复可约（基座 @BeforeEach 也会复位，这里显式验证参数可调语义）
        put("/admin/configs/booking.max-hours", "admin-1", "{\"value\":\"4\"}");
        assertEquals(201, book("stu-1", seatId, tomorrow, 9, 12).getStatusCode().value());
    }

    @Test
    @DisplayName("超出教室开放时间被拒")
    void outOfOpenHours_rejected() {
        long seatId = seat(); // 08:00-22:00
        ResponseEntity<JsonNode> resp = book("stu-1", seatId, tomorrow, 21, 23);
        assertEquals(409, resp.getStatusCode().value());
        assertEquals(40906, code(resp));
    }

    @Test
    @DisplayName("非法时段与过去日期被拒")
    void invalidRangeAndPastDate_rejected() {
        long seatId = seat();
        assertEquals(400, book("stu-1", seatId, tomorrow, 12, 12).getStatusCode().value());
        assertEquals(400, book("stu-1", seatId, tomorrow, 14, 12).getStatusCode().value());
        String yesterday = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).minusDays(1).toString();
        assertEquals(400, book("stu-1", seatId, yesterday, 10, 11).getStatusCode().value());
    }

    @Test
    @DisplayName("历史查询归属隔离_他人不可见")
    void listMine_isolatedFromOthers() {
        long seatId = seat();
        book("stu-1", seatId, tomorrow, 10, 12);

        JsonNode mine = get("/reservations", "stu-1").getBody().get("data");
        assertEquals(1, mine.size());

        assertEquals(404, get("/reservations/" + mine.get(0).get("id").asLong(), "stu-2").getStatusCode().value(),
                "他人查我的预约应 404");
    }

    @Test
    @DisplayName("取消释放占格_同时段可再约")
    void cancel_releasesSlot_forRebooking() {
        long seatId = seat();
        long bookingId = book("stu-1", seatId, tomorrow, 10, 12).getBody().get("data").get("id").asLong();

        ResponseEntity<JsonNode> cancel = delete("/reservations/" + bookingId, "stu-1");
        assertEquals(3, cancel.getBody().get("data").get("status").asInt());
        assertEquals("USER", cancel.getBody().get("data").get("cancelReason").asText());

        assertEquals(201, book("stu-2", seatId, tomorrow, 10, 12).getStatusCode().value(),
                "取消后同时段应可再约");
    }

    @Test
    @DisplayName("再次预约_同座位同时段可改日期")
    void repeat_sameSlot_newDate() {
        long seatId = seat();
        long origin = book("stu-1", seatId, tomorrow, 10, 12).getBody().get("data").get("id").asLong();

        String dayAfter = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(2).toString();
        ResponseEntity<JsonNode> repeat = post("/reservations/" + origin + "/repeat", "stu-1",
                "{\"date\":\"" + dayAfter + "\"}");
        assertEquals(201, repeat.getStatusCode().value());
        assertEquals(dayAfter, repeat.getBody().get("data").get("date").asText());
        assertEquals(10, repeat.getBody().get("data").get("startHour").asInt());
    }

    @Test
    @DisplayName("本人详情可查_状态过滤生效")
    void ownDetail_visible_statusFilterWorks() {
        long seatId = seat();
        long keep = book("stu-1", seatId, tomorrow, 10, 12).getBody().get("data").get("id").asLong();
        long cancelled = book("stu-1", seatId, tomorrow, 14, 16).getBody().get("data").get("id").asLong();
        delete("/reservations/" + cancelled, "stu-1");

        ResponseEntity<JsonNode> detail = get("/reservations/" + keep, "stu-1");
        assertEquals(200, detail.getStatusCode().value());
        assertEquals(keep, detail.getBody().get("data").get("id").asLong());
        org.junit.jupiter.api.Assertions.assertFalse(
                detail.getBody().get("data").get("roomName").isNull(), "详情应带教室名");
        org.junit.jupiter.api.Assertions.assertFalse(
                detail.getBody().get("data").get("seatNo").isNull(), "详情应带座位号");

        assertEquals(1, get("/reservations?status=0", "stu-1").getBody().get("data").size(),
                "过滤待签到应只 1 笔");
        assertEquals(1, get("/reservations?status=3", "stu-1").getBody().get("data").size(),
                "过滤已取消应只 1 笔");
    }

    @Test
    @DisplayName("再次预约不传日期_按原日期重放")
    void repeat_noDate_replaysOriginalDate() {
        long seatId = seat();
        long origin = book("stu-1", seatId, tomorrow, 10, 12).getBody().get("data").get("id").asLong();
        delete("/reservations/" + origin, "stu-1"); // 取消释放占格，原日期才可重放

        ResponseEntity<JsonNode> repeat = post("/reservations/" + origin + "/repeat", "stu-1", "{}");
        assertEquals(201, repeat.getStatusCode().value());
        assertEquals(tomorrow, repeat.getBody().get("data").get("date").asText(),
                "不传日期应沿用原日期");
        assertEquals(10, repeat.getBody().get("data").get("startHour").asInt());
    }

    private ResponseEntity<JsonNode> put(String path, String userId, String json) {
        return rest.exchange(path, org.springframework.http.HttpMethod.PUT,
                new org.springframework.http.HttpEntity<>(json, headers(userId)), JsonNode.class);
    }
}
