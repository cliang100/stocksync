package com.stocksync.stocksync.user;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Demo accounts are throwaway: each one is deleted, with everything in it, a day after it was made. */
@Component
public class DemoCleanup {

    static final Duration MAX_AGE = Duration.ofDays(1);
    private static final int BATCH_SIZE = 500;
    private static final Logger log = LoggerFactory.getLogger(DemoCleanup.class);

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public DemoCleanup(NamedParameterJdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Scheduled(initialDelay = 1, fixedRate = 10, timeUnit = TimeUnit.MINUTES)
    void run() {
        int deleted = deleteCreatedBefore(OffsetDateTime.now().minus(MAX_AGE));
        if (deleted > 0) {
            log.info("Deleted {} expired demo accounts", deleted);
        }
    }

    /** Deletes up to one batch of demo accounts made before the cutoff, children first. Returns how many. */
    public int deleteCreatedBefore(OffsetDateTime cutoff) {
        return transaction.execute(status -> {
            List<Long> ids = jdbc.queryForList(
                    "SELECT id FROM users WHERE demo AND created_at < :cutoff LIMIT :batch",
                    new MapSqlParameterSource("cutoff", cutoff).addValue("batch", BATCH_SIZE), Long.class);
            if (ids.isEmpty()) {
                return 0;
            }
            var owners = new MapSqlParameterSource("ids", ids);
            jdbc.update("DELETE FROM order_items WHERE order_id IN (SELECT id FROM orders WHERE owner_id IN (:ids))", owners);
            jdbc.update("DELETE FROM orders WHERE owner_id IN (:ids)", owners);
            jdbc.update("DELETE FROM channel_listings WHERE product_id IN (SELECT id FROM products WHERE owner_id IN (:ids))", owners);
            jdbc.update("DELETE FROM inventory WHERE product_id IN (SELECT id FROM products WHERE owner_id IN (:ids))", owners);
            jdbc.update("DELETE FROM products WHERE owner_id IN (:ids)", owners);
            jdbc.update("DELETE FROM channel_connections WHERE owner_id IN (:ids)", owners);
            jdbc.update("DELETE FROM unmatched_order_items WHERE owner_id IN (:ids)", owners);
            return jdbc.update("DELETE FROM users WHERE id IN (:ids)", owners);
        });
    }
}
