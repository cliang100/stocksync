package com.stocksync.stocksync.sync;

public interface ChannelClient {

    /**
     * Sets the quantity a channel shows for one SKU. {@code seq} only grows for a listing,
     * so a channel can ignore a push that arrives after a newer one.
     *
     * @throws ChannelPushException when the channel rejects or doesn't answer
     */
    void pushStock(long ownerId, Channel channel, String sku, int quantity, long seq);
}
