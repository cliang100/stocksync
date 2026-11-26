package com.stocksync.stocksync.order;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record PlaceOrderRequest(
    @NotBlank(message = "channel is required") @Size(max = 50, message = "channel must be at most 50 characters") String channel,
    @NotBlank(message = "externalOrderId is required") @Size(max = 100, message = "externalOrderId must be at most 100 characters") String externalOrderId,
    @NotEmpty(message = "items must not be empty") @Size(max = 100, message = "at most 100 items per order") List<@Valid @NotNull OrderItemRequest> items
) {
}