package com.stocksync.stocksync.common;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Fixed-window attempt counters, keyed by caller (an IP address or a user ID).
 *
 * shortcut: counts live in this instance's memory, so they reset on restart and aren't shared
 * between instances. Move them to Redis or the database before running more than one instance.
 */
@Component
public class RateLimiter {

    private record Window(Instant resetAt, int count) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final InstantSource clock;

    public RateLimiter() {
        this(InstantSource.system());
    }

    RateLimiter(InstantSource clock) {
        this.clock = clock;
    }

    /** Counts one attempt for the key, and throws once it has gone over the limit for the current window. */
    public void check(String key, int limit, Duration window) {
        Instant now = clock.instant();
        Window current = windows.compute(key, (k, old) -> old == null || !now.isBefore(old.resetAt())
                ? new Window(now.plus(window), 1)
                : new Window(old.resetAt(), old.count() + 1));
        if (current.count() > limit) {
            throw new TooManyRequestsException(Math.ceilDiv(Duration.between(now, current.resetAt()).toMillis(), 1000));
        }
    }

    @Scheduled(fixedRate = 10, timeUnit = TimeUnit.MINUTES)
    void evictExpired() {
        Instant now = clock.instant();
        windows.values().removeIf(w -> !now.isBefore(w.resetAt()));
    }
}
