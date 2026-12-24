package edu.fudan.campus.reservation;

import edu.fudan.campus.reservation.service.BookingJobs;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.*;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EarlyCheckoutTest extends M1ApiTestBase {
    @MockitoBean Clock clock;
    @Autowired BookingJobs jobs;
    private final ZoneId zone = ZoneId.of("Asia/Shanghai");
    private final LocalDate day = LocalDate.now(zone).plusDays(2);
    private long seat;
    private long room;

    private void at(LocalDateTime now) {
        when(clock.getZone()).thenReturn(zone);
        when(clock.instant()).thenReturn(now.atZone(zone).toInstant());
    }

    private String reserve(int start, int end) {
        at(day.minusDays(1).atTime(22, 45));
        room = createRoom("checkout", "00:00", "00:00");
        seat = addSeat(room, "001", true);
        var result = book("101", seat, day.toString(), start, end);
        assertEquals(201, result.getStatusCode().value());
        return "/reservations/" + result.getBody().at("/data/id").asLong();
    }

    private void signIn(LocalDateTime time) {
        jdbc.update("UPDATE booking SET status=1, checkin_time=?", time);
    }

    @Test
    void earlyCheckinBeforeMidnightReleasesNextDayAndReplayCannotTouchReplacement() {
        String path = reserve(0, 2);
        String checkout = path + "/checkout";
        assertEquals(401, post(checkout, null, null).getStatusCode().value());
        assertEquals(409, post(checkout, "101", null).getStatusCode().value());
        signIn(day.minusDays(1).atTime(23, 5));
        at(day.minusDays(1).atTime(23, 15));
        assertEquals(404, post(checkout, "102", null).getStatusCode().value());
        assertEquals(409, delete(path, "101").getStatusCode().value());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM seat_occupation", Integer.class));

        var left = post(checkout, "101", null).getBody().path("data");
        assertEquals(2, left.path("status").asInt(-1));
        assertEquals(day.minusDays(1).atTime(23, 5), LocalDateTime.parse(left.path("checkinTime").asText()));
        assertEquals(day.minusDays(1).atTime(23, 15), LocalDateTime.parse(left.path("checkoutTime").asText()));
        assertEquals(left, get(path, "101").getBody().path("data"));
        assertEquals(201, book("101", seat, day.toString(), 0, 2).getStatusCode().value());
        at(day.atTime(0, 30));
        assertEquals(left, post(checkout, "101", null).getBody().path("data"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM seat_occupation", Integer.class));
        assertEquals(400, book("102", seat, day.toString(), 0, 2).getStatusCode().value());
        assertEquals(409, book("102", seat, day.toString(), 1, 2).getStatusCode().value());
    }

    @Test
    void onlyElapsedWholeHoursCountAndOriginalRangeIsPreserved() {
        String path = reserve(9, 13);
        signIn(day.atTime(9, 3));
        at(day.atTime(10, 25));
        var result = post(path + "/checkout", "101", null).getBody().path("data");
        assertEquals(2, result.path("status").asInt());
        assertEquals(13, result.path("endHour").asInt());
        assertEquals(List.of(9), jdbc.queryForList("SELECT hour_slot FROM seat_occupation", Integer.class));
        jobs.scanAt(day.atTime(13, 0));
        String query = "?roomId=" + room + "&dateFrom=" + day + "&dateTo=" + day;
        var stats = get("/stats/bookings" + query, "admin").getBody().path("data");
        assertEquals(1, stats.path("completed").asInt());
        assertEquals(0, stats.path("violations").asInt(-1));
        assertEquals(0, stats.path("cancelled").asInt(-1));
        assertEquals(1, get("/stats/seats/utilization" + query, "admin").getBody().at("/data/occupiedHours").asInt());
        assertEquals(201, book("102", seat, day.toString(), 11, 13).getStatusCode().value());
    }

    @Test
    void rejectAtMidnightEndEvenBeforeScheduledCompletion() {
        String path = reserve(22, 24) + "/checkout";
        signIn(day.atTime(22, 0));
        LocalDateTime end = day.plusDays(1).atStartOfDay();
        at(end);
        assertEquals(409, post(path, "101", null).getStatusCode().value());
        jobs.scanAt(end);
        assertEquals(409, post(path, "101", null).getStatusCode().value());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM seat_occupation", Integer.class));
        assertNull(jdbc.queryForObject("SELECT checkout_time FROM booking", LocalDateTime.class));
    }

    @Test
    void cancelledReservationCannotCheckout() {
        String path = reserve(10, 12);
        assertEquals(200, delete(path, "101").getStatusCode().value());
        assertEquals(409, post(path + "/checkout", "101", null).getStatusCode().value());
    }
}
