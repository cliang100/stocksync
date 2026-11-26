package com.stocksync.stocksync.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record VerifyEmailRequest(@NotBlank(message = "token is required") @Size(max = 100) String token) {
}
