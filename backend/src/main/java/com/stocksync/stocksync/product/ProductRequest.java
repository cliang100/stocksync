package com.stocksync.stocksync.product;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ProductRequest(
    @NotBlank(message = "SKU is required") String sku,
    @NotBlank(message = "Name is required") String name,
    @NotNull(message = "onHand is required") @Min(value = 0, message = "onHand must not be negative") Integer onHand
) {
}