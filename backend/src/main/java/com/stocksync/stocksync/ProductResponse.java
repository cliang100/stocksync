package com.stocksync.stocksync;

public record ProductResponse(
    Long id,
    String sku,
    String name,
    Integer onHand,
    Integer reserved,
    Integer available
) {
}