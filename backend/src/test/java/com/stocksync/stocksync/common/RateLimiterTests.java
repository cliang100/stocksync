package com.stocksync.stocksync.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class RateLimiterTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    NamedParameterJdbcTemplate namedJdbc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    private Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private RateLimiter limiter;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM rate_limits");
        limiter = new RateLimiter(namedJdbc, transactionManager, () -> now);
    }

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

    @Test
    void anotherInstanceSharesTheCountAndARestartKeepsIt() {
        RateLimiter other = new RateLimiter(namedJdbc, transactionManager, () -> now);

        limiter.check("login:10.0.0.1", 2, Duration.ofMinutes(1));
        other.check("login:10.0.0.1", 2, Duration.ofMinutes(1));

        RateLimiter restarted = new RateLimiter(namedJdbc, transactionManager, () -> now);
        assertThatThrownBy(() -> restarted.check("login:10.0.0.1", 2, Duration.ofMinutes(1)))
                .isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void aHitCountsEvenWhenTheCallersTransactionRollsBack() {
        TransactionTemplate caller = new TransactionTemplate(transactionManager);
        caller.executeWithoutResult(status -> {
            limiter.check("login:10.0.0.2", 1, Duration.ofMinutes(1));
            status.setRollbackOnly();
        });

        assertThatThrownBy(() -> limiter.check("login:10.0.0.2", 1, Duration.ofMinutes(1)))
                .isInstanceOf(TooManyRequestsException.class);
    }

    @Test
    void concurrentHitsAreAllCounted() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var hits = IntStream.range(0, 40)
                    .mapToObj(i -> (Callable<Boolean>) () -> {
                        try {
                            limiter.check("writes:7", 25, Duration.ofMinutes(1));
                            return true;
                        } catch (TooManyRequestsException e) {
                            return false;
                        }
                    })
                    .toList();
            long allowed = 0;
            for (var result : pool.invokeAll(hits)) {
                if (result.get()) {
                    allowed++;
                }
            }
            assertThat(allowed).isEqualTo(25);
        }
    }

    @Test
    void expiredWindowsAreDeleted() {
        limiter.check("a", 5, Duration.ofMinutes(1));
        limiter.check("b", 5, Duration.ofHours(1));
        now = now.plus(Duration.ofMinutes(2));

        limiter.evictExpired();

        assertThat(jdbc.queryForList("SELECT key FROM rate_limits", String.class)).containsExactly("b");
    }
}
