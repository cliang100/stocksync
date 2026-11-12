package com.stocksync.stocksync.product;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record ProductStockRequest(
    @NotNull(message = "onHand is required") @Min(value = 0, message = "onHand must not be negative") Integer onHand
) {
}