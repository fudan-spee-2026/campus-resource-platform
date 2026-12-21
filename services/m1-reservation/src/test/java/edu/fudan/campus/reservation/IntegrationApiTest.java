package edu.fudan.campus.reservation;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 跨模块占用（RX-01 整教室 BLOCK/RELEASE、RX-02 维修下架/恢复、A09 核查）。
 * 直接以契约 DTO 调 M1 端点（M2/M3 对端未实现，等价于模拟其请求）。
 */
class IntegrationApiTest extends M1ApiTestBase {

    private final String tomorrow = LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(1).toString();

    @Test
    void releaseBeforeBlockCannotResurrectAnExpiredApplication() {
        long room = roomWithSeat();
        assertEquals(0,code(block(room,"m2:71:RELEASE:3","RELEASE",9)));
        assertEquals("RELEASED",block(room,"m2:71:BLOCK:2","BLOCK",9).getBody().at("/data/occupancyStatus").asText());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM room_allocation_fact WHERE state='BLOCKED'",Integer.class));
        assertEquals(0,code(block(room,"m2:72:BLOCK:2","BLOCK",9)));
        assertEquals(40902,code(block(room,"m2:72:BLOCK:2","BLOCK",10)));
    }

    private long roomWithSeat() {
        long room = createRoom("IX-" + System.nanoTime(), "00:00:00", "23:00:00");
        addSeat(room, "S1", false);
        addSeat(room, "S2", true);
        return room;
    }

    private ResponseEntity<JsonNode> block(long roomId, String refId, String action, int... slots) {
        StringBuilder list = new StringBuilder();
        for (int s : slots) {
            list.append(s).append(',');
        }
        String json = """
                {"roomId":%d,"date":"%s","hourSlots":[%s],"action":"%s","refId":"%s"}"""
                .formatted(roomId, tomorrow, list.substring(0, list.length() - 1), action, refId);
        return post("/integration/rooms/block", "svc-m2", json);
    }

    @Test
    @DisplayName("BLOCK生效_个人预约被锁_重放幂等")
    void block_locksPersonal_replayIdempotent() {
        long room = roomWithSeat();

        ResponseEntity<JsonNode> applied = block(room, "m2:100:BLOCK:1", "BLOCK", 9, 10);
        assertEquals(0, code(applied));
        assertEquals("APPLIED", applied.getBody().get("data").get("result").asText());
        assertEquals("BLOCKED", applied.getBody().get("data").get("occupancyStatus").asText());

        // 个人预约被锁时段拒绝（预检第一层给出整教室语义）
        long seat = jdbc.queryForObject("SELECT id FROM seat WHERE room_id=" + room + " LIMIT 1", Long.class);
        ResponseEntity<JsonNode> personal = book("stu-1", seat, tomorrow, 9, 10);
        assertEquals(409, personal.getStatusCode().value());
        assertEquals(40901, code(personal));
        assertTrue(personal.getBody().get("message").asText().contains("整教室"),
                "错误信息应说明是整教室占用");

        // 未锁时段不受影响
        assertEquals(201, book("stu-1", seat, tomorrow, 15, 16).getStatusCode().value());

        // 同 refId 重放 → ALREADY_APPLIED（幂等）
        ResponseEntity<JsonNode> replay = block(room, "m2:100:BLOCK:1", "BLOCK", 9, 10);
        assertEquals(0, code(replay));
        assertEquals("ALREADY_APPLIED", replay.getBody().get("data").get("result").asText());
        assertEquals("BLOCKED", replay.getBody().get("data").get("occupancyStatus").asText());
    }

    @Test
    @DisplayName("其他归属BLOCK同时段被拒_个人既有预约冲突时BLOCK被拒且重试复现409")
    void conflictCases_rejected_rejectedRetryReplays409() {
        long room = roomWithSeat();
        long seat = jdbc.queryForObject("SELECT id FROM seat WHERE room_id=" + room + " LIMIT 1", Long.class);

        // 个人先占 9 点 → M2 BLOCK 冲突（A05 首版：不挤占）
        assertEquals(201, book("stu-1", seat, tomorrow, 9, 10).getStatusCode().value());
        ResponseEntity<JsonNode> rejected = block(room, "m2:200:BLOCK:1", "BLOCK", 9);
        assertEquals(409, rejected.getStatusCode().value());
        assertEquals(40901, code(rejected));

        // bug② 回归：被拒命令同 refId 重试必须复现 409，不得静默 200
        ResponseEntity<JsonNode> retry = block(room, "m2:200:BLOCK:1", "BLOCK", 9);
        assertEquals(409, retry.getStatusCode().value());
        assertEquals(40901, code(retry));

        // 无冲突时段 BLOCK 成功后，其他归属再 BLOCK 同时段 → 40901
        assertEquals(0, code(block(room, "m2:201:BLOCK:1", "BLOCK", 12)));
        assertEquals(40901, code(block(room, "m2:202:BLOCK:1", "BLOCK", 12)));
    }

    @Test
    @DisplayName("RELEASE解除_A09状态流转_释放后可约")
    void release_updatesA09_thenPersonalCanBook() {
        long room = roomWithSeat();
        long seat = jdbc.queryForObject("SELECT id FROM seat WHERE room_id=" + room + " LIMIT 1", Long.class);

        block(room, "m2:300:BLOCK:1", "BLOCK", 9, 10);

        JsonNode blocked = get("/integration/rooms/allocations/m2:300", "svc-m2").getBody().get("data");
        assertEquals("BLOCKED", blocked.get("occupancyStatus").asText());
        assertEquals(1, blocked.get("effectiveVersion").asInt());

        ResponseEntity<JsonNode> release = block(room, "m2:300:RELEASE:2", "RELEASE", 9, 10);
        assertEquals(0, code(release));
        assertEquals("RELEASED", release.getBody().get("data").get("occupancyStatus").asText());
        assertEquals(2, release.getBody().get("data").get("effectiveVersion").asInt());

        JsonNode released = get("/integration/rooms/allocations/m2:300", "svc-m2").getBody().get("data");
        assertEquals("RELEASED", released.get("occupancyStatus").asText(), "释放后核查应答 RELEASED（tombstone）");

        assertEquals(201, book("stu-1", seat, tomorrow, 9, 10).getStatusCode().value(),
                "释放后个人应可约");
    }

    @Test
    @DisplayName("A09未知归属返回NONE")
    void a09_unknownAllocation_returnsNone() {
        JsonNode none = get("/integration/rooms/allocations/m2:999", "svc-m2").getBody().get("data");
        assertEquals("NONE", none.get("occupancyStatus").asText());
        assertEquals(0, none.get("effectiveVersion").asInt());
    }

    @Test
    @DisplayName("命令流水与座位快照落库")
    void commandLogAndSeatSnapshot_persisted() {
        long room = roomWithSeat();
        block(room, "m2:400:BLOCK:1", "BLOCK", 9, 10);
        block(room, "m2:400:RELEASE:2", "RELEASE", 9, 10);

        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM room_allocation_command WHERE ref_id LIKE 'm2:400:%'", Integer.class));
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM room_allocation_fact WHERE allocation_ref='m2:400'", Integer.class),
                "两小时格各一行权威事实");
        // 座位快照 = 2 座位 × 2 小时格 = 4 行（仅审计）
        assertEquals(4, jdbc.queryForObject(
                "SELECT COUNT(*) FROM room_block_seat_snapshot WHERE ref_id='m2:400:BLOCK:1'", Integer.class));
    }

    @Test
    @DisplayName("维修下架_有占用先冲突_干净下架后恢复闭环")
    void offShelf_conflictsThenCleanLifecycle() {
        long busyRoom = roomWithSeat();
        long busySeat = jdbc.queryForObject(
                "SELECT id FROM seat WHERE room_id=" + busyRoom + " LIMIT 1", Long.class);
        assertEquals(201, book("stu-2", busySeat, tomorrow, 9, 10).getStatusCode().value());

        // A05 首版：已有占用 → 冲突，不自动取消
        ResponseEntity<JsonNode> conflict = post("/integration/rooms/off-shelf", "svc-m3",
                "{\"roomId\":" + busyRoom + ",\"workOrderId\":\"WO-1\",\"action\":\"OFF_SHELF\"}");
        assertEquals(409, conflict.getStatusCode().value());

        // 干净教室：下架 → 个人被拒 → 重复工单幂等 → 恢复 → 可约
        long room = roomWithSeat();
        long seat = jdbc.queryForObject("SELECT id FROM seat WHERE room_id=" + room + " LIMIT 1", Long.class);
        assertEquals("APPLIED", post("/integration/rooms/off-shelf", "svc-m3",
                "{\"roomId\":" + room + ",\"workOrderId\":\"WO-2\",\"action\":\"OFF_SHELF\"}")
                .getBody().get("data").asText());

        ResponseEntity<JsonNode> during = book("stu-1", seat, tomorrow, 9, 10);
        assertEquals(40901, code(during), "维修中应拒绝个人预约");

        assertEquals("ALREADY_APPLIED", post("/integration/rooms/off-shelf", "svc-m3",
                "{\"roomId\":" + room + ",\"workOrderId\":\"WO-2\",\"action\":\"OFF_SHELF\"}")
                .getBody().get("data").asText());

        assertEquals("APPLIED", post("/integration/rooms/off-shelf", "svc-m3",
                "{\"roomId\":" + room + ",\"workOrderId\":\"WO-2\",\"action\":\"RESTORE\"}")
                .getBody().get("data").asText());

        assertEquals(201, book("stu-1", seat, tomorrow, 9, 10).getStatusCode().value(),
                "恢复后应可约");
    }

    @Test
    @DisplayName("维修下架遇未来预约按A05拒绝_预约保持待签到")
    void offShelf_withFutureBooking_rejectedByPolicy() {
        long room = roomWithSeat();
        long seat = jdbc.queryForObject("SELECT id FROM seat WHERE room_id=" + room + " LIMIT 1", Long.class);
        book("stu-5", seat, LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).plusDays(3).toString(), 9, 10);

        // A05 首版政策：有已确认占用 → 拒绝下架，预约原样保留（清退+通知路径
        // 仅在 A05 改为"维修自动挤占"时才会可达，见 IntegrationService TODO）
        ResponseEntity<JsonNode> resp = post("/integration/rooms/off-shelf", "svc-m3",
                "{\"roomId\":" + room + ",\"workOrderId\":\"WO-9\",\"action\":\"OFF_SHELF\"}");
        assertEquals(409, resp.getStatusCode().value());

        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking WHERE status = 0", Integer.class), "预约应保持待签到");
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM booking WHERE cancel_reason='REPAIR'", Integer.class));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM notification_outbox WHERE notify_type='ROOM_REPAIR_CANCELLED'",
                Integer.class));
    }
}
