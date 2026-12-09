package com.stocksync.stocksync.common;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fixed-window attempt counters, keyed by caller (an IP address or a user ID). They live in
 * Postgres, so they survive restarts and every instance counts against the same limit.
 */
@Component
public class RateLimiter {

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;
    private final InstantSource clock;

    @Autowired
    public RateLimiter(NamedParameterJdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this(jdbc, transactionManager, InstantSource.system());
    }

    RateLimiter(NamedParameterJdbcTemplate jdbc, PlatformTransactionManager transactionManager, InstantSource clock) {
        this.jdbc = jdbc;
        // A hit must count even when the caller's transaction rolls back, such as a failed login.
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** Counts one attempt for the key, and throws once it has gone over the limit for the current window. */
    public void check(String key, int limit, Duration window) {
        Instant now = clock.instant();
        // One upsert per hit: concurrent hits on a key queue on its row, so none is lost.
        var current = ownTransaction.execute(status -> jdbc.queryForObject("""
                INSERT INTO rate_limits (key, count, reset_at) VALUES (:key, 1, :resetAt)
                ON CONFLICT (key) DO UPDATE SET
                    count = CASE WHEN rate_limits.reset_at <= :now THEN 1 ELSE rate_limits.count + 1 END,
                    reset_at = CASE WHEN rate_limits.reset_at <= :now THEN EXCLUDED.reset_at ELSE rate_limits.reset_at END
                RETURNING count, reset_at""",
                new MapSqlParameterSource("key", key)
                        .addValue("now", Timestamp.from(now))
                        .addValue("resetAt", Timestamp.from(now.plus(window))),
                (rs, i) -> new Window(rs.getInt("count"), rs.getTimestamp("reset_at").toInstant())));
        if (current.count() > limit) {
            throw new TooManyRequestsException(Math.ceilDiv(Duration.between(now, current.resetAt()).toMillis(), 1000));
        }
    }

    private record Window(int count, Instant resetAt) {
    }

    @Scheduled(fixedRate = 10, timeUnit = TimeUnit.MINUTES)
    void evictExpired() {
        jdbc.update("DELETE FROM rate_limits WHERE reset_at <= :now",
                new MapSqlParameterSource("now", Timestamp.from(clock.instant())));
    }
}
