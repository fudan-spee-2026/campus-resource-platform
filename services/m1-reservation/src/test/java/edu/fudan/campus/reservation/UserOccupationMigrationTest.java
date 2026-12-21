package edu.fudan.campus.reservation;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers
class UserOccupationMigrationTest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @Test
    void upgradePreservesOverlappingHistoryAndEnforcesNewUserHours() {
        var dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure().dataSource(dataSource).target("5").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO booking (user_id, seat_id, room_id, date, start_hour, end_hour, status)
                VALUES ('101', 1, 1, '2026-12-22', 9, 10, 0), ('101', 2, 2, '2026-12-22', 9, 10, 0)
                """);
        jdbc.update("""
                INSERT INTO seat_occupation (seat_id, room_id, date, hour_slot, booking_id)
                SELECT seat_id, room_id, date, start_hour, id FROM booking
                """);

        var latest = Flyway.configure().dataSource(dataSource).load();
        latest.migrate();
        assertEquals(0, latest.migrate().migrationsExecuted);
        assertEquals(2, jdbc.queryForObject("""
                SELECT COUNT(*) FROM seat_occupation o JOIN booking b ON o.booking_id=b.id
                WHERE b.user_id='101' AND b.status=0 AND o.user_id IS NULL
                """, Integer.class));

        // 独立检验数据库唯一键，即使并发测试恰好串行完成，也能发现约束缺失。
        String insert = """
                INSERT INTO seat_occupation (user_id, seat_id, room_id, date, hour_slot)
                VALUES ('101', ?, ?, '2026-12-22', 10)
                """;
        jdbc.update(insert, 1, 1);
        assertThrows(DuplicateKeyException.class, () -> jdbc.update(insert, 2, 2));
    }
}
