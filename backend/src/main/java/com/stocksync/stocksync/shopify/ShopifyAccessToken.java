package com.stocksync.stocksync.shopify;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;

import com.stocksync.stocksync.sync.ChannelPushException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Admin API tokens from the client credentials grant. Apps made in Shopify's Dev Dashboard get
 * tokens that last 24 hours, so this asks for a new one shortly before the old one runs out.
 */
class ShopifyAccessToken {

    static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);

    private final HttpClient http;
    private final URI endpoint;
    private final String form;
    private final ObjectMapper json;
    private final InstantSource clock;

    private String token;
    private Instant expiresAt = Instant.MIN;

    ShopifyAccessToken(HttpClient http, URI shopUrl, String clientId, String clientSecret,
                       ObjectMapper json, InstantSource clock) {
        this.http = http;
        this.endpoint = shopUrl.resolve("/admin/oauth/access_token");
        this.form = "grant_type=client_credentials"
                + "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&client_secret=" + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8);
        this.json = json;
        this.clock = clock;
    }

    synchronized String get() {
        if (token == null || !clock.instant().isBefore(expiresAt.minus(REFRESH_MARGIN))) {
            fetch();
        }
        return token;
    }

    /** Forgets the token, after Shopify refused it, so the next request asks for a new one. */
    synchronized void invalidate() {
        token = null;
    }

    private void fetch() {
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new ChannelPushException("Shopify did not answer: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChannelPushException("Interrupted while calling Shopify");
        }

        JsonNode body;
        try {
            body = json.readTree(response.body());
        } catch (JacksonException e) {
            body = json.createObjectNode();
        }
        String accessToken = body.path("access_token").asString("");
        if (response.statusCode() != 200 || accessToken.isBlank()) {
            String error = body.path("error").asString("");
            throw new ChannelPushException("Shopify refused the app credentials (HTTP " + response.statusCode()
                    + (error.isBlank() ? "" : ", " + error) + ")");
        }
        Instant now = clock.instant();
        token = accessToken;
        expiresAt = now.plusSeconds(body.path("expires_in").asLong(0));
    }
}
