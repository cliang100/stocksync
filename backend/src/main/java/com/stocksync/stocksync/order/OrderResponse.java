package com.stocksync.stocksync.order;

import java.time.OffsetDateTime;
import java.util.List;

public record OrderResponse(
    Long id,
    String channel,
    String externalOrderId,
    String status,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt,
    List<OrderItemResponse> items
) {
}