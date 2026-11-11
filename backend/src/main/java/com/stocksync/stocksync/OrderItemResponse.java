package com.stocksync.stocksync;

public record OrderItemResponse(
    Long id,
    Long productId,
    Integer quantity
) {
}