package com.stocksync.stocksync.shopify;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.stocksync.stocksync.common.ErrorResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Receives Shopify's orders/create webhook. Shopify retries anything that isn't a 2xx, so once the
 * signature checks out, every processed order answers 200, even one rejected for lack of stock.
 */
@RestController
@RequestMapping("/webhooks/shopify")
public class ShopifyWebhookController {

    public record WebhookResponse(String externalOrderId, Long orderId, String status, boolean replay,
                                  List<String> skippedSkus) {
    }

    private final ShopifyStore store;
    private final ShopifyOrderImporter importer;
    private final ObjectMapper json;

    public ShopifyWebhookController(ShopifyStore store, ShopifyOrderImporter importer, ObjectMapper json) {
        this.store = store;
        this.importer = importer;
        this.json = json;
    }

    // The body is taken as bytes because the signature covers exactly what Shopify sent.
    @PostMapping("/orders-create")
    public ResponseEntity<?> ordersCreate(@RequestHeader(name = "X-Shopify-Hmac-Sha256", required = false) String hmac,
                                          @RequestBody(required = false) byte[] body) {
        if (!store.isConfigured()) {
            return ErrorResponse.entity(HttpStatus.NOT_FOUND, "No Shopify store is connected");
        }
        if (body == null || !signatureMatches(body, hmac)) {
            return ErrorResponse.entity(HttpStatus.UNAUTHORIZED, "Invalid webhook signature");
        }
        Long ownerId = store.ownerId().orElse(null);
        if (ownerId == null) {
            // Shopify keeps retrying for a while, so the order arrives once the owner signs up.
            return ErrorResponse.entity(HttpStatus.SERVICE_UNAVAILABLE, "The store owner has no StockSync account yet");
        }

        JsonNode order;
        try {
            order = json.readTree(body);
        } catch (JacksonException e) {
            return ErrorResponse.entity(HttpStatus.BAD_REQUEST, "Malformed request body");
        }
        if (order.path("id").asString("").isBlank()) {
            return ErrorResponse.entity(HttpStatus.BAD_REQUEST, "Order has no id");
        }

        var result = importer.importOrder(ownerId, order);
        var placed = result.placed();
        return ResponseEntity.ok(new WebhookResponse(
                result.externalOrderId(),
                placed == null ? null : placed.order().getId(),
                placed == null ? "SKIPPED" : placed.order().getStatus().name(),
                placed != null && placed.replay(),
                result.skippedSkus()));
    }

    private boolean signatureMatches(byte[] body, String header) {
        if (header == null) {
            return false;
        }
        byte[] given;
        try {
            given = Base64.getDecoder().decode(header.trim());
        } catch (IllegalArgumentException e) {
            return false;
        }
        return MessageDigest.isEqual(sign(store.apiSecret(), body), given);
    }

    static byte[] sign(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(body);
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }
}
