package edu.fudan.campus.reservation;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 统计（R1-07）：构造确定性数据后核对计数。
 */
class StatsApiTest extends M1ApiTestBase {

    @Test
    @DisplayName("预约统计计数准确")
    void bookingStats_countsAccurate() {
        String tomorrow = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();
        long room = createRoom("ST-1", "00:00:00", "23:00:00");
        long s1 = addSeat(room, "S1", false);
        long s2 = addSeat(room, "S2", false);

        // 3 笔待签到 + 1 笔取消
        assertEquals(201, book("stu-1", s1, tomorrow, 9, 11).getStatusCode().value());
        assertEquals(201, book("stu-2", s2, tomorrow, 9, 10).getStatusCode().value());
        assertEquals(201, book("stu-1", s1, tomorrow, 15, 16).getStatusCode().value());
        long cancelId = book("stu-2", s2, tomorrow, 15, 16).getBody().get("data").get("id").asLong();
        delete("/reservations/" + cancelId, "stu-2");

        String from = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString();
        String to = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(2).toString();
        JsonNode stats = get("/stats/bookings?dateFrom=" + from + "&dateTo=" + to, "admin-1")
                .getBody().get("data");

        assertEquals(4, stats.get("total").asInt());
        assertEquals(3, stats.get("pending").asInt());
        assertEquals(1, stats.get("cancelled").asInt());
        assertEquals(0, stats.get("checkedIn").asInt());
        assertEquals(0, stats.get("violations").asInt());
    }

    @Test
    @DisplayName("座位利用统计口径正确")
    void seatUtilization_measuresCorrectly() {
        String tomorrow = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();
        long room = createRoom("ST-2", "00:00:00", "23:00:00");
        long s1 = addSeat(room, "S1", false);
        addSeat(room, "S2", false);

        book("stu-1", s1, tomorrow, 9, 11); // 2 小时格
        book("stu-1", s1, tomorrow, 14, 15); // 1 小时格

        String from = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).toString();
        String to = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(2).toString();
        JsonNode util = get("/stats/seats/utilization?dateFrom=" + from + "&dateTo=" + to, "admin-1")
                .getBody().get("data");

        assertEquals(3, util.get("occupiedHours").asInt(), "个人占用小时格 = 2+1");
        assertEquals(2, util.get("activeSeats").asInt(), "启用座位数 = 2");
    }
}
