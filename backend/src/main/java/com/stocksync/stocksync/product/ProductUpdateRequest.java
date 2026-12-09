package com.stocksync.stocksync.product;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Fields left out stay as they are. */
public record ProductUpdateRequest(
    @Pattern(regexp = ".*\\S.*", message = "SKU must not be blank") @Size(max = 64, message = "SKU must be at most 64 characters") String sku,
    @Pattern(regexp = ".*\\S.*", message = "Name must not be blank") @Size(max = 200, message = "Name must be at most 200 characters") String name
) {
}
