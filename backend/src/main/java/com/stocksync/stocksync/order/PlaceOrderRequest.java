package com.stocksync.stocksync.order;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record PlaceOrderRequest(
    @NotBlank(message = "channel is required") String channel,
    @NotBlank(message = "externalOrderId is required") String externalOrderId,
    @NotNull(message = "items is required") @NotEmpty(message = "items must not be empty") @Size(min = 1, message = "items must not be empty") List<OrderItemRequest> items
) {
}