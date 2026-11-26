package com.stocksync.stocksync.product;

import java.time.OffsetDateTime;
import java.util.List;

public record ProductResponse(
    Long id,
    String sku,
    String name,
    Integer onHand,
    Integer reserved,
    Integer available,
    List<ListingStatus> listings
) {

    /** What one channel shows for this product, and whether it's caught up. */
    public record ListingStatus(String channel, String status, Integer syncedQuantity, OffsetDateTime syncedAt, String lastError) {
    }
}
