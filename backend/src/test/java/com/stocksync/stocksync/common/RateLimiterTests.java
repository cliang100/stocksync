package com.stocksync.stocksync.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

class RateLimiterTests {

    private Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final RateLimiter limiter = new RateLimiter(() -> now);

    @Test
    void blocksOverTheLimitUntilTheWindowResets() {
        limiter.check("a", 2, Duration.ofMinutes(1));
        limiter.check("a", 2, Duration.ofMinutes(1));
        now = now.plusSeconds(20);
        assertThatThrownBy(() -> limiter.check("a", 2, Duration.ofMinutes(1)))
                .isInstanceOfSatisfying(TooManyRequestsException.class,
                        e -> assertThat(e.retryAfterSeconds()).isEqualTo(40));
        assertThatCode(() -> limiter.check("b", 2, Duration.ofMinutes(1))).doesNotThrowAnyException();

        now = now.plusSeconds(40);
        assertThatCode(() -> limiter.check("a", 2, Duration.ofMinutes(1))).doesNotThrowAnyException();
    }
}
