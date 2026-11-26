package com.stocksync.stocksync.auth;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class DisposableEmailValidator implements ConstraintValidator<NotDisposableEmail, String> {

    private static final Set<String> DOMAINS = load();

    @Override
    public boolean isValid(String email, ConstraintValidatorContext context) {
        if (email == null) {
            return true; // @NotBlank reports missing emails
        }
        String domain = email.substring(email.lastIndexOf('@') + 1).trim().toLowerCase(Locale.ROOT);
        // Check the domain and each parent, so mx.mailinator.com is caught too.
        while (!DOMAINS.contains(domain)) {
            int dot = domain.indexOf('.');
            if (dot < 0) {
                return true;
            }
            domain = domain.substring(dot + 1);
        }
        return false;
    }

    private static Set<String> load() {
        try (InputStream in = DisposableEmailValidator.class.getResourceAsStream("/disposable-email-domains.txt")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::trim)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
