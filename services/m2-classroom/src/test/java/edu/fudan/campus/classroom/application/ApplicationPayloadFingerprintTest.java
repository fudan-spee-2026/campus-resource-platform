package edu.fudan.campus.classroom.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ApplicationPayloadFingerprintTest {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 10);
    private final ApplicationRules rules = new ApplicationRules(
            Clock.fixed(Instant.parse("2026-11-02T00:00:00Z"), ZoneOffset.UTC));

    @Test
    void equivalentNormalizedPayloadHasSameFingerprintDespiteNewSubmissionTime() {
        var first = rules.prepare(101L, DATE, 9, 11, "  study \n");
        var laterRules = new ApplicationRules(Clock.fixed(Instant.parse("2026-11-03T00:00:00Z"), ZoneOffset.UTC));
        var later = laterRules.prepare(101L, DATE, 9, 11, "study");
        assertThat(first.submittedAt()).isNotEqualTo(later.submittedAt());
        assertThat(first.expiresAt()).isNotEqualTo(later.expiresAt());
        assertThat(ApplicationPayloadFingerprint.sha256(first)).isEqualTo(ApplicationPayloadFingerprint.sha256(later));
    }

    static Stream<Arguments> changedBusinessFields() {
        return Stream.of(
                Arguments.of(102L, DATE, 9, 11, "study"),
                Arguments.of(101L, DATE.plusDays(1), 9, 11, "study"),
                Arguments.of(101L, DATE, 10, 11, "study"),
                Arguments.of(101L, DATE, 9, 12, "study"),
                Arguments.of(101L, DATE, 9, 11, "Study"),
                Arguments.of(101L, DATE, 9, 11, "stu dy"));
    }

    @ParameterizedTest
    @MethodSource("changedBusinessFields")
    void changingAnyBusinessFieldChangesFingerprint(long roomId, LocalDate date, int start, int end, String purpose) {
        String original = ApplicationPayloadFingerprint.sha256(rules.prepare(101L, DATE, 9, 11, "study"));
        String changed = ApplicationPayloadFingerprint.sha256(rules.prepare(roomId, date, start, end, purpose));
        assertThat(changed).isNotEqualTo(original);
    }

    @Test
    void hashesFixedOrderedUtf8JsonWithEscapedTextAndNumericRoomId() throws Exception {
        var input = rules.prepare(101L, DATE, 9, 11, "学习\"A\"\nnext");
        String referenceJson = "{\"roomId\":101,\"date\":\"2026-11-10\",\"startHour\":9,\"endHour\":11,"
                + "\"purpose\":\"学习\\\"A\\\"\\nnext\"}";
        String reference = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(referenceJson.getBytes(StandardCharsets.UTF_8)));
        assertThat(ApplicationPayloadFingerprint.sha256(input)).isEqualTo(reference).matches("[0-9a-f]{64}");
    }
}
