package edu.fudan.campus.classroom.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.fudan.campus.classroom.space.SpaceDirectory;
import edu.fudan.campus.common.security.Actor;
import edu.fudan.campus.common.security.CampusHttp;
import edu.fudan.campus.common.security.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers
class ReservationCancellationTest {
    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("campus_m2").withUsername("m2_test").withPassword(UUID.randomUUID().toString());

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", MYSQL::getJdbcUrl);
        r.add("spring.datasource.username", MYSQL::getUsername);
        r.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Autowired ApplicationApi applications;
    @Autowired SpaceDirectory directory;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @MockitoBean CampusHttp remote;
    @MockitoBean Clock clock;

    @Test
    void earlyEndPersistsRemainingSlotsAndWaitsForMatchingReleaseReceipt() throws Exception {
        var zone = ZoneId.of("Asia/Shanghai");
        var time = Instant.parse("2026-11-02T02:30:00Z");
        when(clock.getZone()).thenReturn(zone);
        when(clock.instant()).thenReturn(time);
        directory.bootstrap(java.util.List.of());
        db.update("""
                INSERT INTO sys_user(id,username,display_name,password_hash,department_code,status,created_at,updated_at)
                VALUES(7,'applicant','申请人',?,'SPEE','ACTIVE',NOW(),NOW())
                """, UUID.randomUUID().toString());
        db.update("""
                INSERT INTO room_application(id,applicant_id,department,room_id,room_name,date,start_hour,end_hour,
                    purpose,status,version,first_approver,expires_at,request_id,fingerprint)
                VALUES(17,7,'SPEE',1,'HGX204','2026-11-02',8,12,'考试','APPROVED',3,8,
                    '2026-11-01 15:00:00','cancel-17','example')
                """);
        var mvc = MockMvcBuilders.standaloneSetup(applications)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        var actor = new Actor("7", "申请人", "SPEE", Set.of());
        try {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null));
            for (int i = 0; i < 2; i++) {
                mvc.perform(post("/applications/17/cancel").contentType("application/json")
                                .content("{\"expectedVersion\":3}"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ENDING_EARLY"))
                        .andExpect(jsonPath("$.data.version").value(4));
            }
        } finally {
            SecurityContextHolder.clearContext();
        }

        var attempts = new AtomicInteger();
        when(remote.call(eq("m1"), eq(HttpMethod.POST), eq("/integration/rooms/block"), any()))
                .thenAnswer(invocation -> {
                    JsonNode request = invocation.getArgument(3);
                    assertThat(request.path("action").asText()).isEqualTo("RELEASE");
                    assertThat(request.path("refId").asText()).isEqualTo("m2:17:RELEASE:4");
                    assertThat(request.path("hourSlots").toString()).isEqualTo("[10,11]");
                    // A lost receipt must not finalize the cancellation. Retry crosses an hour boundary.
                    if (attempts.incrementAndGet() == 1) return json.createObjectNode().put("refId","wrong");
                    return json.createObjectNode().put("refId","m2:17:RELEASE:4").put("result","ALREADY_APPLIED");
                });
        applications.deliver();
        assertThat(db.queryForObject("SELECT status FROM room_application", String.class)).isEqualTo("ENDING_EARLY");
        assertThat(db.queryForObject("SELECT status FROM integration_outbox WHERE event_type='RELEASE'", String.class))
                .isEqualTo("READY");
        when(clock.instant()).thenReturn(time.plusSeconds(3600));
        applications.deliver();
        assertThat(attempts.get()).isEqualTo(2);
        assertThat(db.queryForObject("SELECT status FROM room_application", String.class)).isEqualTo("ENDED_EARLY");
        assertThat(db.queryForList("SELECT event_type FROM application_history ORDER BY version", String.class))
                .containsExactly("ENDING_EARLY", "ENDED_EARLY");
        assertThat(db.queryForObject("SELECT status FROM integration_outbox WHERE event_type='RELEASE'", String.class))
                .isEqualTo("SUCCEEDED");
    }
}
