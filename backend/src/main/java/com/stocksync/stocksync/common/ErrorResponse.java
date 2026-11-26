package com.stocksync.stocksync.common;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

public record ErrorResponse(int status, String error, String message, Map<String, String> fieldErrors) {

    public static ErrorResponse of(HttpStatus status, String message) {
        return new ErrorResponse(status.value(), status.getReasonPhrase(), message, null);
    }

    public static ResponseEntity<ErrorResponse> entity(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(of(status, message));
    }
}
