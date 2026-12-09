package com.stocksync.stocksync.order;

/** {@code productId} is null once the product has been deleted. */
public record OrderItemResponse(
    Long id,
    Long productId,
    Integer quantity
) {
}