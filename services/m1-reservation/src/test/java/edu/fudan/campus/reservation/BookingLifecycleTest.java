package edu.fudan.campus.reservation;

import com.fasterxml.jackson.databind.JsonNode;
import edu.fudan.campus.reservation.service.BookingJobs;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import java.time.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class BookingLifecycleTest extends M1ApiTestBase {
    @Autowired BookingJobs jobs;
    private final LocalDate day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(2);

    @Test
    void adminInventoryRetainsDisabledSeatsAndRejectsStudents() {
        long room = createRoom("inventory", "08:00", "22:00");
        long seat = addSeat(room, "1", true);
        String path = "/rooms/" + room + "/seats";
        assertEquals(403, get("/admin" + path, "101").getStatusCode().value());
        patch("/admin/seats/" + seat, "admin", "{\"status\":0}");
        assertEquals(0, get(path, "101").getBody().path("data").size());
        assertEquals(0, get("/admin" + path, "admin").getBody().at("/data/0/status").asInt(-1));
        patch("/admin/seats/" + seat, "admin", "{\"status\":1}");
        assertEquals(seat, get(path, "101").getBody().at("/data/0/id").asLong());
    }

    @Test
    void seatMapKeepsNumbersAcrossReservationsAndRoomBlocks() {
        long room = createRoom("Map", "08:00", "22:00");
        long first = addSeat(room, "001", true);
        long second = addSeat(room, "002", false);
        String path = "/rooms/" + room + "/seats";
        String slot = path + "?date=" + day + "&startHour=10&endHour=12";
        String map = slot + "&includeUnavailable=true";
        assertEquals(400, get(path + "?includeUnavailable=true", "101").getStatusCode().value());

        // 仅部分时间重叠也要标灰，原查询仍只列可约座位。
        assertEquals(201, book("101", first, day.toString(), 9, 11).getStatusCode().value());
        var rows = get(map, "102").getBody().path("data");
        assertEquals(2, rows.size());
        assertEquals(first, rows.get(0).path("id").asLong());
        assertEquals("RESERVED", rows.get(0).path("unavailableReason").asText());
        assertEquals(second, rows.get(1).path("id").asLong());
        assertFalse(rows.get(1).has("unavailableReason"));
        assertEquals(1, get(slot, "102").getBody().path("data").size());
        assertEquals(1, get(map + "&hasPower=true", "102").getBody().path("data").size());

        String later = path + "?date=" + day + "&startHour=11&endHour=12";
        assertFalse(get(later + "&includeUnavailable=true", "102").getBody().at("/data/0").has("unavailableReason"));
        for (String action : new String[]{"BLOCK", "RELEASE"}) {
            assertEquals(0, code(post("/integration/rooms/block", "svc-m2", """
                    {"roomId":%d,"date":"%s","hourSlots":[11],"action":"%s","refId":"m2:70:%s:2"}
                    """.formatted(room, day, action, action))));
            var mapped = get(later + "&includeUnavailable=true", "102").getBody().path("data");
            assertEquals(2, mapped.size());
            boolean blocked = action.equals("BLOCK");
            assertEquals(blocked ? 0 : 2, get(later, "102").getBody().path("data").size());
            for (var seat : mapped) {
                if (blocked) assertEquals("ROOM_BLOCKED", seat.path("unavailableReason").asText());
                else assertFalse(seat.has("unavailableReason"));
            }
        }
    }

    @Test
    void fractionalHoursNeverReserveOrOccupy() {
        long room = createRoom("Strict", "08:00", "22:00");
        long seat = addSeat(room, "01", false);
        for (String hours : new String[]{"13.5,14", "13,14.5", "13.5,14.5"}) {
            String[] values = hours.split(",");
            assertEquals(400, post("/reservations", "101", """
                    {"seatId":%d,"date":"%s","startHour":%s,"endHour":%s}
                    """.formatted(seat, day, values[0], values[1])).getStatusCode().value());
        }
        assertEquals(0, count("booking"));
        assertEquals(0, count("seat_occupation"));
        assertEquals(4, get("/reservations/policy", "101").getBody().at("/data/maxHours").asInt());
        assertEquals(400, book("101", seat, day.toString(), 9, 14).getStatusCode().value());
        assertEquals(201, book("101", seat, day.toString(), 9, 13).getStatusCode().value());
    }

    @Test
    void operatorCanFindDepartmentRoomsWithoutGrantingStudentsAccess() {
        long room = createRoom("Other", "08:00", "22:00");
        patch("/admin/rooms/" + room, "admin", """
                {"department":"OTHER"}
                """);
        assertEquals(0, get("/rooms", "101").getBody().at("/data").size());
        assertEquals(403, get("/stats/rooms", "101").getStatusCode().value());
        assertEquals(403, get("/rooms/" + room + "/checkin-code", "101").getStatusCode().value());
        assertEquals(room, get("/stats/rooms", "admin").getBody().at("/data/0/id").asLong());
        assertEquals(room, get("/admin/rooms", "admin").getBody().at("/data/0/id").asLong());
        assertEquals(200, get("/rooms/" + room + "/checkin-code", "admin").getStatusCode().value());
    }

    @Test
    void remindersTimeoutReleaseAndStatsAreIdempotent() {
        long room = createRoom("A", "08:00", "22:00");
        long seat = addSeat(room, "1", true);
        long other = createRoom("B", "08:00", "22:00");
        assertEquals(201,book("101",seat,day.toString(),9,11).getStatusCode().value());
        var start = day.atTime(9,0);
        jobs.scanAt(start.minusMinutes(16));
        assertEquals(0, count("notification_outbox"));
        for (var minute : new int[]{-15,-15,9,10,10,14}) jobs.scanAt(start.plusMinutes(minute));
        assertEquals(2,count("notification_outbox"));
        assertEquals(2,count("seat_occupation"));
        jobs.scanAt(start.plusMinutes(15));
        jobs.scanAt(start.plusMinutes(16));
        assertEquals(java.util.List.of("REMIND_BEFORE_START", "REMIND_AFTER_START", "NOSHOW_CANCELLED"),
                jdbc.queryForList("SELECT notify_type FROM notification_outbox WHERE recipient_user_id='101' ORDER BY id",String.class));
        assertEquals(3, jdbc.queryForObject("""
                SELECT COUNT(*) FROM notification_outbox WHERE payload->>'$.roomName'='A'
                AND payload->>'$.seatNo'='1' AND payload->>'$.date'=? AND payload->>'$.startHour'='9'
                """, Integer.class, day.toString()));
        assertEquals(0,count("seat_occupation"));
        assertEquals(1,count("violation"));
        assertEquals("NOSHOW",jdbc.queryForObject("SELECT cancel_reason FROM booking", String.class));
        String query = "?dateFrom="+day+"&dateTo="+day+"&roomId=";
        assertEquals(0,get("/stats/bookings"+query+other,"admin").getBody().at("/data/violations").asInt(-1));
        assertEquals(1,get("/stats/bookings"+query+room,"admin").getBody().at("/data/violations").asInt(-1));
        assertEquals(14,get("/stats/seats/utilization"+query+room,"admin").getBody().at("/data/capacityHours").asInt());
    }

    @Test
    void departmentAndTimeFiltersMatchReservationRules() {
        long id = createRoom("课程楼", "08:00", "22:00");
        long seat = addSeat(id,"01",true);
        patch("/admin/rooms/"+id,"admin","{\"department\":\"SPEE\"}");
        assertEquals(1,get("/rooms?department=SPEE&building=TB","101").getBody().path("data").size());
        assertEquals(0,get("/rooms?building=OTHER","101").getBody().path("data").size());
        assertEquals(400,book("101",seat,day.minusDays(2).toString(),0,1).getStatusCode().value());
        assertEquals(201,book("101",seat,day.toString(),9,10).getStatusCode().value());
        String path = "/rooms/"+id+"/seats?hasPower=true&date="+day;
        assertEquals(0,get(path+"&startHour=9&endHour=10","101").getBody().path("data").size());
        assertEquals(1,get(path+"&startHour=10&endHour=11","101").getBody().path("data").size());
        patch("/admin/rooms/"+id,"admin","{\"department\":\"CS\"}");
        assertEquals(403,book("101",seat,day.toString(),10,11).getStatusCode().value());
        assertEquals(403,get(path+"&startHour=10&endHour=11","101").getStatusCode().value());
    }

    @Test
    void projectionFailureDoesNotAdmitNewBooking() {
        long room = createRoom("D","08:00","22:00");
        long seat = addSeat(room,"1",true);
        org.mockito.Mockito.doThrow(new org.springframework.web.client.RestClientException("unavailable"))
                .when(directory).load(org.mockito.ArgumentMatchers.any());
        assertEquals(503,book("101",seat,day.toString(),9,10).getStatusCode().value());
        assertEquals(0,count("booking"));
    }

    private int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class); }

    @Test
    void headerCannotImpersonateAdminAndWrongServiceCannotWrite() {
        var headers = new HttpHeaders();
        headers.set("X-User-Id","admin");
        assertEquals(401,rest.exchange("/admin/rooms",HttpMethod.GET,new HttpEntity<>(headers),JsonNode.class)
                .getStatusCode().value());
        assertEquals(403,get("/admin/rooms","101").getStatusCode().value());
        assertEquals(403,post("/integration/rooms/block","svc-m3","{}").getStatusCode().value());
        assertEquals(403,post("/integration/rooms/off-shelf","svc-m2","{}").getStatusCode().value());
        assertEquals(403,post("/rooms","101","{\"password\":\"private-input\"}").getStatusCode().value());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE detail LIKE '%private-input%'",Integer.class));
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE operator_id='101'",Integer.class)>0);
    }

    @Test
    void concurrentOverlappingBookingsInDifferentRoomsHaveOneWinner() throws Exception {
        long a = addSeat(createRoom("A", "08:00", "22:00"), "01", true);
        long b = addSeat(createRoom("B", "08:00", "22:00"), "01", true);
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var first = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return book("101", a, day.toString(), 9, 11);
            });
            var second = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return book("101", b, day.toString(), 10, 12);
            });
            var left = first.get(10, TimeUnit.SECONDS);
            var right = second.get(10, TimeUnit.SECONDS);
            boolean leftWon = left.getStatusCode().value() == 201;
            assertEquals(201, (leftWon ? left : right).getStatusCode().value());
            assertEquals(409, (leftWon ? right : left).getStatusCode().value());
            assertEquals(40901, code(leftWon ? right : left));
            assertEquals(1, count("booking"));
            assertEquals(2, count("seat_occupation"));
            assertEquals(2, jdbc.queryForObject("""
                    SELECT COUNT(*) FROM seat_occupation o JOIN booking b ON o.booking_id=b.id
                    WHERE o.user_id='101' AND o.seat_id=b.seat_id AND o.seat_id=?
                      AND o.hour_slot>=b.start_hour AND o.hour_slot<b.end_hour
                    """, Integer.class, leftWon ? a : b));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void roomAndSeatCannotWinSimultaneously() throws Exception {
        long room = createRoom("R","08:00","22:00");
        long seat = addSeat(room,"1",true);
        var pool = Executors.newFixedThreadPool(2);
        var barrier = new CyclicBarrier(2);
        try {
            var first = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return book("12",seat,day.toString(),10,11).getStatusCode().value();
            });
            var second = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return post("/integration/rooms/block","svc-m2","""
                        {"roomId":%d,"date":"%s","hourSlots":[10],"action":"BLOCK","refId":"m2:9:BLOCK:1"}
                        """.formatted(room,day)).getStatusCode().value();
            });
            int a=first.get(10,TimeUnit.SECONDS), b=second.get(10,TimeUnit.SECONDS);
            assertTrue(a==201 && b==409 || a==409 && b==200, a+"/"+b);
            assertEquals(1,count("room_allocation_fact")+count("seat_occupation"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void repairHoldsAreIndependentAndLateCommandsCannotReopen() {
        long room = createRoom("C","08:00","22:00");
        long seat = addSeat(room,"1",true);
        for (String op : new String[]{"1:OFF_SHELF","2:OFF_SHELF","1:RESTORE","1:OFF_SHELF","2:RESTORE"}) {
            String[] args = op.split(":");
            assertEquals(0,code(post("/integration/rooms/off-shelf","svc-m3","""
                {"roomId":%d,"workOrderId":"%s","action":"%s"}
                """.formatted(room,args[0],args[1]))));
            var rows = get("/rooms/" + room + "/seats?date=" + day
                    + "&startHour=9&endHour=10&includeUnavailable=true", "101").getBody().path("data");
            assertEquals(1, rows.size());
            assertEquals(seat, rows.get(0).path("id").asLong());
            if (!op.equals("2:RESTORE")) {
                assertEquals("MAINTENANCE", rows.get(0).path("unavailableReason").asText());
                assertEquals(409, book("101", seat, day.toString(), 9, 10).getStatusCode().value());
            } else assertFalse(rows.get(0).has("unavailableReason"));
        }
        assertEquals(201,book("101",seat,day.toString(),9,10).getStatusCode().value());
    }
}
