package edu.fudan.campus.classroom.integration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/** Local scheduling policy; no HTTP result interpretation. */
@ConfigurationProperties("campus.m2.outbox")
public record OutboxPolicy(@DefaultValue("30s") Duration leaseDuration,
                           @DefaultValue("1s") Duration initialRetry,
                           @DefaultValue("300s") Duration maxRetry,
                           @DefaultValue("8") int attentionAfter,
                           @DefaultValue("100") int maxBatchSize) {
    public OutboxPolicy {
        if (!bounded(leaseDuration, Duration.ofHours(1)) || !bounded(initialRetry, Duration.ofDays(1))
                || !bounded(maxRetry, Duration.ofDays(1)) || initialRetry.compareTo(maxRetry) > 0
                || attentionAfter < 1 || maxBatchSize < 1 || maxBatchSize > 1000) {
            throw new IllegalArgumentException("Invalid outbox scheduling configuration");
        }
    }

    public Duration retryDelay(int attempt, Duration minimumDelay) {
        if (attempt < 1 || (minimumDelay != null && (minimumDelay.isNegative()
                || minimumDelay.compareTo(Duration.ofDays(365)) > 0))) {
            throw new IllegalArgumentException("Invalid outbox retry parameters");
        }
        Duration delay = attempt >= attentionAfter ? maxRetry : initialRetry;
        for (int i = 1; i < attempt && delay.compareTo(maxRetry) < 0; i++) {
            Duration doubled = delay.multipliedBy(2);
            delay = doubled.compareTo(maxRetry) > 0 ? maxRetry : doubled;
        }
        return minimumDelay != null && minimumDelay.compareTo(delay) > 0 ? minimumDelay : delay;
    }

    private static boolean bounded(Duration value, Duration max) {
        return value != null && value.compareTo(Duration.ofMillis(1)) >= 0 && value.compareTo(max) <= 0;
    }
}
