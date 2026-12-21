package edu.fudan.campus.classroom.application;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApplicationRulesTest {
    private static final Instant NOW = Instant.parse("2026-11-02T00:00:00Z"); // Shanghai 08:00
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 2);
    private final ApplicationRules rules = new ApplicationRules(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void preparesHalfOpenHoursAndShanghaiTimesRegardlessOfClockZone() {
        var input = rules.prepare(101L, TODAY, 9, 11, "\u2003小组 讨论\n");
        assertThat(input.purpose()).isEqualTo("小组 讨论");
        assertThat(input.hourSlots()).containsExactly(9, 10);
        assertThat(input.startAt()).isEqualTo(Instant.parse("2026-11-02T01:00:00Z"));
        assertThat(input.endAt()).isEqualTo(Instant.parse("2026-11-02T03:00:00Z"));
        assertThat(input.submittedAt()).isEqualTo(NOW);
        assertThat(input.expiresAt()).isEqualTo(input.startAt());
        assertThatThrownBy(() -> input.hourSlots().add(11)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void midnightEndMeansNextDayAndIncludesHourTwentyThree() {
        var input = rules.prepare(101L, TODAY, 22, 24, "晚间讨论");
        assertThat(input.hourSlots()).containsExactly(22, 23);
        assertThat(input.endAt()).isEqualTo(Instant.parse("2026-11-02T16:00:00Z"));
        assertThat(Duration.between(input.startAt(), input.endAt())).isEqualTo(Duration.ofHours(2));
    }

    @Test
    void defaultMaximumIsEightHoursAndCanBeConfiguredIndependentlyOfSeatBookings() {
        assertThat(rules.prepare(101L, TODAY, 9, 17, "全天研讨").hourSlots()).hasSize(8);
        assertBadInput(() -> rules.prepare(101L, TODAY, 9, 18, "过长"));
        var longer = new ApplicationRules(Clock.fixed(NOW, ZoneOffset.UTC), 12, Duration.ofHours(24));
        assertThat(longer.prepare(101L, TODAY, 9, 21, "长时研讨").hourSlots()).hasSize(12);
        var shorter = new ApplicationRules(Clock.fixed(NOW, ZoneOffset.UTC), 4, Duration.ofHours(24));
        assertBadInput(() -> shorter.prepare(101L, TODAY, 9, 14, "超过自定义上限"));
    }

    @ParameterizedTest
    @CsvSource({"-1,2", "0,-1", "9,9", "11,9", "23,25", "24,24", "25,26"})
    void rejectsInvalidHourBoundaries(int start, int end) {
        assertBadInput(() -> rules.prepare(101L, TODAY.plusDays(1), start, end, "讨论"));
    }

    static Stream<Arguments> missingOrInvalidFields() {
        return Stream.of(
                Arguments.of(null, TODAY, 9, 10, "讨论"),
                Arguments.of(0L, TODAY, 9, 10, "讨论"),
                Arguments.of(-1L, TODAY, 9, 10, "讨论"),
                Arguments.of(101L, null, 9, 10, "讨论"),
                Arguments.of(101L, TODAY, null, 10, "讨论"),
                Arguments.of(101L, TODAY, 9, null, "讨论"),
                Arguments.of(101L, TODAY, 9, 10, null),
                Arguments.of(101L, TODAY, 9, 10, ""),
                Arguments.of(101L, TODAY, 9, 10, " \n\t\u2003"),
                Arguments.of(101L, TODAY, 9, 10, "\u00A0\u2007\u202F"),
                Arguments.of(101L, TODAY, 9, 10, "\uD800"));
    }

    @ParameterizedTest
    @MethodSource("missingOrInvalidFields")
    void rejectsMissingFieldsAndInvalidPurpose(Long room, LocalDate date, Integer start, Integer end, String purpose) {
        assertBadInput(() -> rules.prepare(room, date, start, end, purpose));
    }

    @Test
    void countsPurposeUnicodeCharactersAfterStrippingOnlyOuterWhitespace() {
        assertThat(rules.prepare(101L, TODAY, 9, 10, " " + "学".repeat(500) + " ").purpose()).hasSize(500);
        String emoji = "😀".repeat(500);
        assertThat(rules.prepare(101L, TODAY, 9, 10, emoji).purpose()).isEqualTo(emoji);
        assertBadInput(() -> rules.prepare(101L, TODAY, 9, 10, "学".repeat(501)));
        assertBadInput(() -> rules.prepare(101L, TODAY, 9, 10, "😀".repeat(501)));
    }

    @Test
    void startEqualToNowAndPastDatesAreRejected() {
        assertBadInput(() -> rules.prepare(101L, TODAY, 8, 9, "刚好开始"));
        assertBadInput(() -> rules.prepare(101L, TODAY, 7, 9, "已经开始"));
        assertBadInput(() -> rules.prepare(101L, TODAY.minusDays(1), 22, 24, "昨天"));
        var justBefore = new ApplicationRules(Clock.fixed(NOW.minusNanos(1), ZoneOffset.UTC));
        assertThat(justBefore.prepare(101L, TODAY, 8, 9, "尚未开始").expiresAt()).isEqualTo(NOW);
    }

    @Test
    void expiryIsTheEarlierOfConfiguredTimeoutAndReservationStart() {
        assertThat(rules.prepare(101L, TODAY.plusDays(2), 9, 10, "两天后").expiresAt())
                .isEqualTo(NOW.plus(Duration.ofHours(24)));
        assertThat(rules.prepare(101L, TODAY.plusDays(1), 8, 9, "恰好一天后").expiresAt())
                .isEqualTo(NOW.plus(Duration.ofHours(24)));
        var twoHours = new ApplicationRules(Clock.fixed(NOW, ZoneOffset.UTC), 8, Duration.ofHours(2));
        assertThat(twoHours.prepare(101L, TODAY.plusDays(2), 9, 10, "自定义截止").expiresAt())
                .isEqualTo(NOW.plus(Duration.ofHours(2)));
        assertThat(twoHours.prepare(101L, TODAY, 9, 10, "开始更早").expiresAt())
                .isEqualTo(Instant.parse("2026-11-02T01:00:00Z"));
    }

    @Test
    void hugeConfiguredTimeoutStillClampsToStartWithoutOverflow() {
        var huge = new ApplicationRules(Clock.fixed(NOW, ZoneOffset.UTC), 8, Duration.ofSeconds(Long.MAX_VALUE));
        var input = huge.prepare(101L, TODAY, 9, 10, "截止仍以开始为准");
        assertThat(input.expiresAt()).isEqualTo(input.startAt());
    }

    @Test
    void expiryIsInclusiveAtTheDeadlineWithoutSleeping() {
        assertThat(rules.isExpired(NOW.plusNanos(1))).isFalse();
        assertThat(rules.isExpired(NOW)).isTrue();
        assertThat(rules.isExpired(NOW.minusNanos(1))).isTrue();
    }

    @Test
    void rejectsInvalidServerConfiguration() {
        assertThatThrownBy(() -> new ApplicationRules(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ApplicationRules(Clock.systemUTC(), 0, Duration.ofHours(24)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ApplicationRules(Clock.systemUTC(), 25, Duration.ofHours(24)))
                .isInstanceOf(IllegalArgumentException.class);
        for (Duration timeout : new Duration[]{null, Duration.ZERO, Duration.ofSeconds(-1)}) {
            assertThatThrownBy(() -> new ApplicationRules(Clock.systemUTC(), 8, timeout))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    static Stream<String> invalidKeys() {
        return Stream.of(null, "", " \t", "k".repeat(129));
    }

    @ParameterizedTest
    @MethodSource("invalidKeys")
    void requiresBoundedNonblankIdempotencyKey(String key) {
        assertBadInput(() -> rules.requireIdempotencyKey(key));
    }

    @Test
    void preservesTheExactClientKeyAndAcceptsUpperBoundary() {
        assertThat(rules.requireIdempotencyKey("k".repeat(128))).hasSize(128);
        assertThat(rules.requireIdempotencyKey(" request-1 ")).isEqualTo(" request-1 ");
        assertThat(rules.requireIdempotencyKey("request-1"))
                .isNotEqualTo(rules.requireIdempotencyKey(" request-1 "));
    }

    private static void assertBadInput(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(CommonErrorCode.BAD_REQUEST));
    }
}
