package com.stocksync.stocksync.user;

public class EmailNotVerifiedException extends RuntimeException {

    public EmailNotVerifiedException(String action) {
        super("Verify your email address to " + action);
    }
}
