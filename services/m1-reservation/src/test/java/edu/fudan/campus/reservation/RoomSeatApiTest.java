package edu.fudan.campus.reservation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.fasterxml.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 教室/座位主数据（RD-01/RD-02）与停用清退联动。
 */
class RoomSeatApiTest extends M1ApiTestBase {

    @Test
    @DisplayName("建教室后列表可查_重名被拒")
    void createRoom_listed_duplicateRejected() {
        long id = createRoom("R-A", "08:00:00", "22:00:00");

        ResponseEntity<JsonNode> list = get("/rooms", "stu-1");
        assertEquals(200, list.getStatusCode().value());
        assertTrue(list.getBody().get("data").size() >= 1, "列表应含新建教室");

        ResponseEntity<JsonNode> dup = post("/rooms", "admin-1",
                """
                        {"name":"R-A","building":"TB","openTime":"08:00:00","closeTime":"22:00:00"}""");
        assertEquals(409, dup.getStatusCode().value());
        assertEquals(40900, code(dup));
        assertEquals(id, list.getBody().get("data").get(0).get("id").asLong());
    }

    @Test
    @DisplayName("座位列表按插座筛选")
    void seatList_filteredByPower() {
        long room = createRoom("R-B", "08:00:00", "22:00:00");
        addSeat(room, "S1", true);
        addSeat(room, "S2", false);

        JsonNode all = get("/rooms/" + room + "/seats", "stu-1").getBody().get("data");
        assertEquals(2, all.size());

        JsonNode powered = get("/rooms/" + room + "/seats?hasPower=true", "stu-1").getBody().get("data");
        assertEquals(1, powered.size());
        assertEquals("S1", powered.get(0).get("seatNo").asText());
    }

    @Test
    @DisplayName("重复登记座位幂等跳过")
    void batchSeats_duplicateSkipped() {
        long room = createRoom("R-C", "08:00:00", "22:00:00");
        post("/admin/rooms/" + room + "/seats", "admin-1", "{\"seats\":[{\"seatNo\":\"S1\",\"hasPower\":true}]}");

        ResponseEntity<JsonNode> again = post("/admin/rooms/" + room + "/seats", "admin-1",
                "{\"seats\":[{\"seatNo\":\"S1\",\"hasPower\":true}]}");
        assertEquals(0, code(again));
        assertEquals(0, again.getBody().get("data").size(), "重复编号不应新增");
    }

    @Test
    @DisplayName("停用教室自动清退未来预约并写发件箱")
    void disableRoom_cancelsFutureBookingsAndNotifies() {
        long room = createRoom("R-D", "00:00:00", "23:00:00");
        long seat = addSeat(room, "S1", false);
        String tomorrow = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();
        assertEquals(201, book("stu-9", seat, tomorrow, 10, 12).getStatusCode().value());

        ResponseEntity<JsonNode> disable = patch("/admin/rooms/" + room, "admin-1", "{\"status\":0}");
        assertEquals(0, disable.getBody().get("data").get("status").asInt(), "禁用后应为停用态");

        Integer reason = jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking WHERE cancel_reason = 'ROOM_DISABLED'", Integer.class);
        assertEquals(1, reason, "预约应被清退并留痕");
        Integer outbox = jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification_outbox WHERE notify_type = 'ROOM_DISABLED_CANCELLED'",
                Integer.class);
        assertEquals(1, outbox, "清退应产生通知入箱");
    }

    @Test
    @DisplayName("停用座位自动清退该座位未来预约")
    void disableSeat_cancelsItsFutureBookings() {
        long room = createRoom("R-E", "00:00:00", "23:00:00");
        long seat = addSeat(room, "S1", false);
        String tomorrow = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();
        book("stu-9", seat, tomorrow, 10, 12);

        patch("/admin/seats/" + seat, "admin-1", "{\"status\":0}");

        Integer reason = jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking WHERE cancel_reason = 'SEAT_DISABLED'", Integer.class);
        assertEquals(1, reason);
    }

    @Test
    @DisplayName("教室停用后个人预约被拒且管理列表含停用")
    void disabledRoom_rejectsBooking_adminListIncludesIt() {
        long room = createRoom("R-F", "00:00:00", "23:00:00");
        long seat = addSeat(room, "S1", false);
        patch("/admin/rooms/" + room, "admin-1", "{\"status\":0}");

        String tomorrow = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();
        ResponseEntity<JsonNode> resp = book("stu-1", seat, tomorrow, 10, 11);
        assertEquals(404, resp.getStatusCode().value());
        assertEquals(40400, code(resp));

        JsonNode adminList = get("/admin/rooms?includeDisabled=true", "admin-1").getBody().get("data");
        assertTrue(adminList.size() >= 1, "管理列表应包含停用教室");
    }

    @Test
    @DisplayName("修改教室开放时间生效")
    void updateRoom_openHoursApplied() {
        long room = createRoom("R-G", "08:00:00", "20:00:00");
        patch("/admin/rooms/" + room, "admin-1",
                "{\"openTime\":\"09:00:00\",\"closeTime\":\"21:00:00\"}");

        ResponseEntity<JsonNode> updated = get("/rooms/" + room + "/seats", "stu-1"); // 教室启用即 200
        assertEquals(200, updated.getStatusCode().value());
        String closeTime = jdbc.queryForObject(
                "SELECT close_time FROM room WHERE id = " + room, String.class);
        assertEquals("21:00:00", closeTime);
    }
}
