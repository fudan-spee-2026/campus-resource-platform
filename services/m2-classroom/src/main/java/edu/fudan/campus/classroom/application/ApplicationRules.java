package edu.fudan.campus.classroom.application;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/** M2-private input rules. Does not authenticate, read rooms, persist or call another service. */
public final class ApplicationRules {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");
    private final Clock clock;
    private final int maximumHours;
    private final Duration approvalTimeout;

    public ApplicationRules(Clock clock) {
        this(clock, 8, Duration.ofHours(24));
    }

    public ApplicationRules(Clock clock, int maximumHours, Duration approvalTimeout) {
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maximumHours < 1 || maximumHours > 24) {
            throw new IllegalArgumentException("maximumHours must be between 1 and 24");
        }
        if (approvalTimeout == null || approvalTimeout.isZero() || approvalTimeout.isNegative()) {
            throw new IllegalArgumentException("approvalTimeout must be positive");
        }
        this.maximumHours = maximumHours;
        this.approvalTimeout = approvalTimeout;
    }

    public PreparedInput prepare(Long roomId, LocalDate date, Integer startHour, Integer endHour, String purpose) {
        if (roomId == null || roomId <= 0) {
            throw badRequest("教室 ID 须为正整数");
        }
        if (date == null || startHour == null || endHour == null
                || startHour < 0 || startHour >= endHour || endHour > 24) {
            throw badRequest("须提供日期和合法的单日整点区间");
        }
        if (endHour - startHour > maximumHours) {
            throw badRequest("申请时长超过配置上限");
        }
        if (purpose == null || !StandardCharsets.UTF_8.newEncoder().canEncode(purpose)) {
            throw badRequest("须提供合法的用途文本");
        }
        String normalizedPurpose = purpose.strip();
        int purposeLength = normalizedPurpose.codePointCount(0, normalizedPurpose.length());
        if (normalizedPurpose.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                || purposeLength > 500) {
            throw badRequest("用途去除首尾空白后须为 1 至 500 个字符");
        }
        // Read once: time validation, submittedAt and expiry share one reference instant.
        Instant now = clock.instant();
        Instant start = date.atTime(startHour, 0).atZone(BUSINESS_ZONE).toInstant();
        if (!start.isAfter(now)) {
            throw badRequest("预约开始时间须晚于当前时间");
        }
        Instant end = endHour == 24
                ? date.plusDays(1).atStartOfDay(BUSINESS_ZONE).toInstant()
                : date.atTime(endHour, 0).atZone(BUSINESS_ZONE).toInstant();
        Duration untilStart = Duration.between(now, start);
        Duration wait = approvalTimeout.compareTo(untilStart) < 0 ? approvalTimeout : untilStart;
        return new PreparedInput(roomId, date, startHour, endHour, normalizedPurpose, now,
                start, end, now.plus(wait), IntStream.range(startHour, endHour).boxed().toList());
    }

    /** Preserve the key; normalization must not silently merge different client commands. */
    public String requireIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.codePointCount(0, key.length()) > 128) {
            throw badRequest("Idempotency-Key 须为 1 至 128 个字符的非空值");
        }
        return key;
    }

    /** now == expiresAt is already expired. Workflow stages must reuse the stored expiry. */
    public boolean isExpired(Instant expiresAt) {
        return !clock.instant().isBefore(Objects.requireNonNull(expiresAt, "expiresAt"));
    }

    private static BusinessException badRequest(String message) {
        return new BusinessException(CommonErrorCode.BAD_REQUEST, message);
    }

    /** Internal value only; not an HTTP DTO, database entity or M1 command. */
    public record PreparedInput(long roomId, LocalDate date, int startHour, int endHour, String purpose,
                                Instant submittedAt, Instant startAt, Instant endAt, Instant expiresAt,
                                List<Integer> hourSlots) {
        public PreparedInput {
            hourSlots = List.copyOf(hourSlots);
        }
    }
}
