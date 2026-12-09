package com.stocksync.stocksync.sync;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Stands in for the Amazon and eBay APIs, and for Shopify on every account but the store owner's.
 * It fails a share of pushes on purpose so retries can be seen working.
 */
// shortcut: Amazon and eBay have no real client; each needs one, plus OAuth, to go live
@Component
public class MockChannelClient implements ChannelClient {

    private record Listing(int quantity, long seq) {
    }

    private final Map<String, Listing> listings = new ConcurrentHashMap<>();
    private final double failureRate;

    public MockChannelClient(@Value("${stocksync.channels.mock-failure-rate:0}") double failureRate) {
        this.failureRate = failureRate;
    }

    @Override
    public void pushStock(long ownerId, Channel channel, String sku, int quantity, long seq) {
        if (ThreadLocalRandom.current().nextDouble() < failureRate) {
            throw new ChannelPushException(channel + " timed out (simulated)");
        }
        // keep the newest push, like a real channel comparing versions
        listings.merge(ownerId + "/" + channel + "/" + sku, new Listing(quantity, seq),
                (old, pushed) -> pushed.seq() > old.seq() ? pushed : old);
    }

    public Integer quantity(long ownerId, Channel channel, String sku) {
        Listing listing = listings.get(ownerId + "/" + channel + "/" + sku);
        return listing == null ? null : listing.quantity();
    }
}
