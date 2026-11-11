package com.stocksync.stocksync;

import java.time.OffsetDateTime;
import java.util.List;

public record OrderResponse(
    Long id,
    String channel,
    String externalOrderId,
    String status,
    OffsetDateTime createdAt,
    List<OrderItemResponse> items
) {
}