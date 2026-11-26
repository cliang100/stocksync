package com.stocksync.stocksync.product;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ProductRequest(
    @NotBlank(message = "SKU is required") @Size(max = 64, message = "SKU must be at most 64 characters") String sku,
    @NotBlank(message = "Name is required") @Size(max = 200, message = "Name must be at most 200 characters") String name,
    @NotNull(message = "onHand is required") @Min(value = 0, message = "onHand must not be negative") Integer onHand
) {
}