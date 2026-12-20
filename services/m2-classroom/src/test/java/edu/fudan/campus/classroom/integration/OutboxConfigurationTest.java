package edu.fudan.campus.classroom.integration;

import edu.fudan.campus.classroom.config.OutboxConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(OutboxConfiguration.class);

    @Test
    void configuredDurationsAndBoundsBindAndDriveRetryScheduling() {
        runner.withPropertyValues("campus.m2.outbox.lease-duration=45s", "campus.m2.outbox.initial-retry=2s",
                "campus.m2.outbox.max-retry=20s", "campus.m2.outbox.attention-after=4", "campus.m2.outbox.max-batch-size=7")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    OutboxPolicy policy = context.getBean(OutboxPolicy.class);
                    assertThat(policy.leaseDuration()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(policy.maxBatchSize()).isEqualTo(7);
                    assertThat(policy.retryDelay(3, null)).isEqualTo(Duration.ofSeconds(8));
                    assertThat(policy.retryDelay(4, null)).isEqualTo(Duration.ofSeconds(20));
                    assertThat(policy.retryDelay(Integer.MAX_VALUE, Duration.ofSeconds(60))).isEqualTo(Duration.ofSeconds(60));
                });
    }

    @Test
    void invalidConfigurationPreventsStartup() {
        for (String property : new String[]{"lease-duration=0s", "initial-retry=0s", "max-retry=0s",
                "max-retry=500us", "max-batch-size=0", "attention-after=0", "max-batch-size=1001"}) {
            runner.withPropertyValues("campus.m2.outbox." + property).run(context -> assertThat(context).hasFailed());
        }
        runner.withPropertyValues("campus.m2.outbox.initial-retry=60s", "campus.m2.outbox.max-retry=30s")
                .run(context -> assertThat(context).hasFailed());
    }
}
