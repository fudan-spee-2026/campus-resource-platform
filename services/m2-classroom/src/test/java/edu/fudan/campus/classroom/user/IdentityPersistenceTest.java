package edu.fudan.campus.classroom.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.classroom.config.IdentityFoundationConfig;
import edu.fudan.campus.classroom.config.IdentityTimestampHandler;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/** Pure Java safety checks. Database/mapper integration still requires MySQL. */
class IdentityPersistenceTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Test
    void accidentalEntitySerializationDoesNotExposeThePasswordHash() {
        UserAccount user = new UserAccount();
        user.setUsername("applicant_a");
        user.setPasswordHash("fixture-sensitive-hash");
        JsonNode json = new ObjectMapper().valueToTree(user);
        assertEquals("applicant_a", json.path("username").asText());
        assertFalse(json.has("passwordHash"));
        assertFalse(json.toString().contains("fixture-sensitive-hash"));
    }

    @Test
    void insertUsesTheServerClockAndShanghaiTimezone() {
        Clock fixed = Clock.fixed(Instant.parse("2026-11-01T14:00:00Z"), ZONE);
        UserAccount user = new UserAccount();
        user.setCreatedAt(LocalDateTime.of(2000, 1, 1, 0, 0));
        new IdentityTimestampHandler(fixed).insertFill(SystemMetaObject.forObject(user));
        assertEquals(LocalDateTime.of(2026, 11, 1, 22, 0), user.getCreatedAt());
        assertEquals(user.getCreatedAt(), user.getUpdatedAt());
    }

    @Test
    void updateChangesUpdatedAtEvenWhenAnOldValueIsAlreadyPresent() {
        UserAccount user = new UserAccount();
        LocalDateTime created = LocalDateTime.of(2026, 11, 1, 22, 0);
        user.setCreatedAt(created);
        user.setUpdatedAt(created);
        Clock later = Clock.fixed(Instant.parse("2026-11-01T16:00:00Z"), ZONE);
        new IdentityTimestampHandler(later).updateFill(SystemMetaObject.forObject(user));
        assertEquals(created, user.getCreatedAt());
        assertEquals(LocalDateTime.of(2026, 11, 2, 0, 0), user.getUpdatedAt());
    }

    @Test
    void configuredBusinessClockHasTheRequiredTimezone() {
        assertEquals(ZONE, new IdentityFoundationConfig().businessClock().getZone());
    }
}
