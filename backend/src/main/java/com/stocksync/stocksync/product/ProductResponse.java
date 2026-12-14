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

    public record ListingStatus(String channel, String status, Integer syncedQuantity, OffsetDateTime syncedAt, String lastError) {
    }
}
