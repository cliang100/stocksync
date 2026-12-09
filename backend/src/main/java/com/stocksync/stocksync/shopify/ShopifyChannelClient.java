package com.stocksync.stocksync.shopify;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.stocksync.stocksync.sync.Channel;
import com.stocksync.stocksync.sync.ChannelClient;
import com.stocksync.stocksync.sync.ChannelPushException;
import com.stocksync.stocksync.sync.SyncWorker;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Pushes available quantities to one Shopify store through the Admin GraphQL API. Every failure
 * becomes a {@link ChannelPushException}, so {@link SyncWorker}'s retries and backoff apply.
 */
public class ShopifyChannelClient implements ChannelClient {

    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    static final int MAX_THROTTLE_RETRIES = 2;
    // Longer waits are left to the worker's backoff, so one throttled push can't hold up the batch.
    static final Duration MAX_THROTTLE_WAIT = Duration.ofSeconds(10);

    private static final String LOCATION_QUERY = """
            query { locations(first: 1) { nodes { id } } }""";

    private static final String VARIANT_QUERY = """
            query ($query: String!) {
              productVariants(first: 10, query: $query) { nodes { sku inventoryItem { id } } }
            }""";

    private static final String SET_QUANTITIES = """
            mutation ($input: InventorySetQuantitiesInput!, $idempotencyKey: String!) {
              inventorySetQuantities(input: $input) @idempotent(key: $idempotencyKey) {
                userErrors { code field message }
              }
            }""";

    private final HttpClient http;
    private final URI endpoint;
    private final ShopifyAccessToken accessToken;
    private final ObjectMapper json;
    private final Sleeper sleeper;

    private final Map<String, String> inventoryItemIds = new ConcurrentHashMap<>();
    private volatile String locationId;

    public ShopifyChannelClient(String shopDomain, String apiVersion, String clientId, String clientSecret,
                                ObjectMapper json) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(),
                URI.create("https://" + shopDomain), apiVersion, clientId, clientSecret, json,
                InstantSource.system(), Thread::sleep);
    }

    ShopifyChannelClient(HttpClient http, URI shopUrl, String apiVersion, String clientId, String clientSecret,
                         ObjectMapper json, InstantSource clock, Sleeper sleeper) {
        this.http = http;
        this.endpoint = shopUrl.resolve("/admin/api/" + apiVersion + "/graphql.json");
        this.accessToken = new ShopifyAccessToken(http, shopUrl, clientId, clientSecret, json, clock);
        this.json = json;
        this.sleeper = sleeper;
    }

    @Override
    public void pushStock(long ownerId, Channel channel, String sku, int quantity, long seq) {
        String locationId = locationId();
        String inventoryItemId = inventoryItemId(sku);

        ObjectNode change = json.createObjectNode()
                .put("inventoryItemId", inventoryItemId)
                .put("locationId", locationId)
                .put("quantity", quantity)
                // StockSync is the source of truth, so the push overwrites whatever Shopify has.
                .putNull("changeFromQuantity");
        ObjectNode input = json.createObjectNode()
                .put("name", "available")
                .put("reason", "correction")
                .put("referenceDocumentUri", "gid://stocksync/ListingSync/" + seq);
        input.putArray("quantities").add(change);
        ObjectNode variables = json.createObjectNode();
        variables.set("input", input);
        // One key per push, reused if the request is resent after throttling, so Shopify applies it once.
        variables.put("idempotencyKey", UUID.randomUUID().toString());

        JsonNode userErrors = execute(SET_QUANTITIES, variables).path("inventorySetQuantities").path("userErrors");
        if (!userErrors.isEmpty()) {
            JsonNode first = userErrors.get(0);
            String code = first.path("code").asString();
            if ("INVALID_INVENTORY_ITEM".equals(code)) {
                inventoryItemIds.remove(sku);
            } else if ("INVALID_LOCATION".equals(code)) {
                locationId = null;
            }
            throw new ChannelPushException("Shopify refused the update (" + code + "): " + first.path("message").asString());
        }
    }

    private String locationId() {
        String id = locationId;
        if (id == null) {
            JsonNode nodes = execute(LOCATION_QUERY, json.createObjectNode()).path("locations").path("nodes");
            if (nodes.isEmpty()) {
                throw new ChannelPushException("The Shopify store has no location to hold stock");
            }
            // shortcut: uses the store's first location; stores that ship from several need a chosen one
            id = nodes.get(0).path("id").asString();
            locationId = id;
        }
        return id;
    }

    private String inventoryItemId(String sku) {
        String cached = inventoryItemIds.get(sku);
        if (cached != null) {
            return cached;
        }
        String search = "sku:\"" + sku.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        JsonNode nodes = execute(VARIANT_QUERY, json.createObjectNode().put("query", search))
                .path("productVariants").path("nodes");
        // The search matches tokens, so "AB-1" can also find "AB-12".
        for (JsonNode variant : nodes) {
            if (sku.equals(variant.path("sku").asString())) {
                String id = variant.path("inventoryItem").path("id").asString();
                inventoryItemIds.put(sku, id);
                return id;
            }
        }
        throw new ChannelPushException("No Shopify variant has SKU " + sku);
    }

    /** Sends one GraphQL request and returns its data, waiting out throttling a couple of times. */
    private JsonNode execute(String query, ObjectNode variables) {
        String body = json.createObjectNode().put("query", query).<ObjectNode>set("variables", variables).toString();

        for (int attempt = 0; ; attempt++) {
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .header("X-Shopify-Access-Token", accessToken.get())
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = send(request);
            Duration wait;
            if (response.statusCode() == 429) {
                wait = retryAfter(response);
            } else {
                JsonNode result = parse(response);
                JsonNode errors = result.path("errors");
                if (errors.isEmpty()) {
                    return result.path("data");
                }
                if (!isThrottled(errors)) {
                    throw new ChannelPushException("Shopify GraphQL error: " + errors.get(0).path("message").asString());
                }
                wait = untilBucketRefills(result.path("extensions").path("cost"));
            }
            if (attempt >= MAX_THROTTLE_RETRIES || wait.compareTo(MAX_THROTTLE_WAIT) > 0) {
                throw new ChannelPushException("Shopify is throttling requests; retry in " + wait.toSeconds() + "s");
            }
            pause(wait);
        }
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new ChannelPushException("Shopify did not answer: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChannelPushException("Interrupted while calling Shopify");
        }
    }

    private void pause(Duration wait) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChannelPushException("Interrupted while waiting out Shopify throttling");
        }
    }

    private JsonNode parse(HttpResponse<String> response) {
        int status = response.statusCode();
        if (status == 401) {
            accessToken.invalidate();
            throw new ChannelPushException("Shopify rejected the access token (HTTP 401)");
        }
        if (status == 403) {
            throw new ChannelPushException("The Shopify app lacks a required scope (HTTP 403)");
        }
        if (status < 200 || status >= 300) {
            throw new ChannelPushException("Shopify returned HTTP " + status);
        }
        try {
            return json.readTree(response.body());
        } catch (JacksonException e) {
            throw new ChannelPushException("Shopify sent a response that isn't JSON");
        }
    }

    private static boolean isThrottled(JsonNode errors) {
        for (JsonNode error : errors) {
            if ("THROTTLED".equals(error.path("extensions").path("code").asString())) {
                return true;
            }
        }
        return false;
    }

    private static Duration retryAfter(HttpResponse<String> response) {
        return response.headers().firstValue("Retry-After")
                .map(value -> {
                    try {
                        return Duration.ofMillis((long) Math.ceil(Double.parseDouble(value) * 1000));
                    } catch (NumberFormatException e) {
                        return null;
                    }
                })
                .orElse(Duration.ofSeconds(1));
    }

    /** How long until the cost bucket holds enough points for the request that was refused. */
    private static Duration untilBucketRefills(JsonNode cost) {
        double needed = cost.path("requestedQueryCost").asDouble()
                - cost.path("throttleStatus").path("currentlyAvailable").asDouble();
        double restoreRate = cost.path("throttleStatus").path("restoreRate").asDouble();
        if (needed <= 0 || restoreRate <= 0) {
            return Duration.ofSeconds(1);
        }
        return Duration.ofMillis((long) Math.ceil(needed / restoreRate * 1000));
    }
}
