package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.stocksync.stocksync.security.SecurityConfig;

class SecurityConfigTests {

    @Test
    void refusesMissingOrShortJwtSecret() {
        assertThatThrownBy(() -> new SecurityConfig("")).hasMessageContaining("JWT_SECRET");
        assertThatThrownBy(() -> new SecurityConfig("too-short")).hasMessageContaining("JWT_SECRET");
    }
}
