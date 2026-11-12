package com.stocksync.stocksync.order;

public record OrderItemResponse(
    Long id,
    Long productId,
    Integer quantity
) {
}