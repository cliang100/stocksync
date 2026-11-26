package com.stocksync.stocksync.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SignupRequest(
    @Email(message = "email must be valid") @NotDisposableEmail @NotBlank(message = "email is required") @Size(max = 254, message = "email is too long") String email,
    @Size(min = 8, max = 72, message = "password must be 8 to 72 characters") @NotBlank(message = "password is required") String password
) {
}
