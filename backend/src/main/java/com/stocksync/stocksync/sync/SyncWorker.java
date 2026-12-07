package com.stocksync.stocksync.sync;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Pushes pending listings to their channels. Safe to run on several instances at once. */
@Component
public class SyncWorker {

    static final int BATCH_SIZE = 50;
    public static final int MAX_ATTEMPTS = 6;
    static final Duration LEASE = Duration.ofSeconds(30);

    private static final Logger log = LoggerFactory.getLogger(SyncWorker.class);

    private final ChannelSyncRepository repository;
    private final ChannelClient client;

    public SyncWorker(ChannelSyncRepository repository, ChannelClient client) {
        this.repository = repository;
        this.client = client;
    }

    /** Returns how many listings it tried to push. */
    public int runOnce() {
        var claims = repository.claimDue(BATCH_SIZE, LEASE);
        for (var claim : claims) {
            try {
                client.pushStock(claim.ownerId(), claim.channel(), claim.sku(), claim.available(), claim.seq());
                repository.recordSuccess(claim);
            } catch (RuntimeException e) {
                // Anything else (a client bug, a response it can't parse) counts as a failed attempt too,
                // so one bad listing can't stall the rest of the batch or retry forever.
                boolean expected = e instanceof ChannelPushException;
                String error = expected ? e.getMessage() : "Unexpected error";
                Duration retryIn = backoff(claim.attempts() + 1);
                if (expected) {
                    log.info("Push of {} to {} failed (attempt {}), retrying in {}s: {}",
                            claim.sku(), claim.channel(), claim.attempts() + 1, retryIn.toSeconds(), error);
                } else {
                    log.error("Push of {} to {} failed unexpectedly (attempt {})",
                            claim.sku(), claim.channel(), claim.attempts() + 1, e);
                }
                repository.recordFailure(claim, error, retryIn, MAX_ATTEMPTS);
            }
        }
        return claims.size();
    }

    /** 2s, 4s, 8s ... capped at 5 minutes. */
    public static Duration backoff(int attempt) {
        return Duration.ofSeconds(Math.min(300, 1L << Math.min(attempt, 9)));
    }

    @Component
    @ConditionalOnProperty(name = "stocksync.sync.worker-enabled", havingValue = "true", matchIfMissing = true)
    static class Schedule {

        private final SyncWorker worker;

        Schedule(SyncWorker worker) {
            this.worker = worker;
        }

        @Scheduled(fixedDelayString = "${stocksync.sync.poll-ms:1000}")
        void poll() {
            worker.runOnce();
        }
    }
}
