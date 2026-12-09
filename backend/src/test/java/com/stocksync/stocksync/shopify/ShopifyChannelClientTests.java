package com.stocksync.stocksync.shopify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.stocksync.stocksync.sync.Channel;
import com.stocksync.stocksync.sync.ChannelPushException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ShopifyChannelClientTests {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final List<Duration> sleeps = new ArrayList<>();
    private Instant now = Instant.parse("2026-12-01T00:00:00Z");
    private FakeShopify shopify;
    private ShopifyChannelClient client;

    @BeforeEach
    void setUp() throws IOException {
        shopify = new FakeShopify();
        client = new ShopifyChannelClient(HttpClient.newHttpClient(), shopify.shopUrl(), "2026-10",
                "client-id", "client-secret", json, () -> now, sleeps::add);
    }

    @AfterEach
    void tearDown() {
        shopify.close();
    }

    private JsonNode variables(int request) {
        return json.readTree(shopify.requests().get(request).body()).path("variables");
    }

    private String query(int request) {
        return json.readTree(shopify.requests().get(request).body()).path("query").asString();
    }

    @Test
    void setsTheAvailableQuantityAtTheStoresLocation() {
        shopify.respond("locations.json").respond("product-variants.json").respond("inventory-set-quantities.json");

        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 42, 7);

        assertThat(shopify.requests()).hasSize(3)
                .allSatisfy(request -> {
                    assertThat(request.path()).isEqualTo("/admin/api/2026-10/graphql.json");
                    assertThat(request.accessToken()).isEqualTo("test-access-token");
                });
        assertThat(variables(1).path("query").asString()).isEqualTo("sku:\"MUG-RED\"");
        assertThat(query(2)).contains("inventorySetQuantities(input: $input) @idempotent(key: $idempotencyKey)");

        JsonNode input = variables(2).path("input");
        assertThat(input.path("name").asString()).isEqualTo("available");
        assertThat(input.path("reason").asString()).isEqualTo("correction");
        assertThat(input.path("referenceDocumentUri").asString()).isEqualTo("gid://stocksync/ListingSync/7");
        JsonNode change = input.path("quantities").get(0);
        // the exact-SKU variant, not MUG-RED-12 which the token search also returned
        assertThat(change.path("inventoryItemId").asString()).isEqualTo("gid://shopify/InventoryItem/30322695");
        assertThat(change.path("locationId").asString()).isEqualTo("gid://shopify/Location/124656943");
        assertThat(change.path("quantity").asInt()).isEqualTo(42);
        assertThat(change.has("changeFromQuantity")).isTrue();
        assertThat(change.path("changeFromQuantity").isNull()).isTrue();
        assertThat(variables(2).path("idempotencyKey").asString()).isNotBlank();
        assertThat(shopify.tokenRequests()).singleElement().extracting(FakeShopify.Request::body)
                .isEqualTo("grant_type=client_credentials&client_id=client-id&client_secret=client-secret");
    }

    @Test
    void asksForANewTokenShortlyBeforeTheOldOneExpires() {
        shopify.respond("locations.json").respond("product-variants.json")
                .respond("inventory-set-quantities.json").respond("inventory-set-quantities.json")
                .respond("inventory-set-quantities.json");

        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 5, 1);
        now = now.plus(Duration.ofHours(23));
        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 4, 2);
        assertThat(shopify.tokenRequests()).hasSize(1);

        now = now.plus(Duration.ofMinutes(56));
        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 3);
        assertThat(shopify.tokenRequests()).hasSize(2);
    }

    @Test
    void aRefusedTokenIsDroppedAndReplacedOnTheNextPush() {
        shopify.respond(401, Map.of(), "invalid-token.json")
                .respond("locations.json").respond("product-variants.json").respond("inventory-set-quantities.json");

        assertThatThrownBy(() -> client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1))
                .isInstanceOf(ChannelPushException.class)
                .hasMessage("Shopify rejected the access token (HTTP 401)");
        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1);

        assertThat(shopify.tokenRequests()).hasSize(2);
    }

    @Test
    void refusedAppCredentialsAreAFailedPush() {
        shopify.respondToTokenRequest(400, "access-token-not-permitted.json");

        assertThatThrownBy(() -> client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1))
                .isInstanceOf(ChannelPushException.class)
                .hasMessage("Shopify refused the app credentials (HTTP 400, shop_not_permitted)");
        assertThat(shopify.requests()).isEmpty();
    }

    @Test
    void looksUpTheLocationAndInventoryItemOnce() {
        shopify.respond("locations.json").respond("product-variants.json")
                .respond("inventory-set-quantities.json").respond("inventory-set-quantities.json");

        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 5, 1);
        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 4, 2);

        assertThat(shopify.requests()).hasSize(4);
        assertThat(variables(3).path("input").path("quantities").get(0).path("quantity").asInt()).isEqualTo(4);
        assertThat(variables(3).path("idempotencyKey").asString())
                .isNotEqualTo(variables(2).path("idempotencyKey").asString());
    }

    @Test
    void waitsOutA429AndResendsWithTheSameIdempotencyKey() {
        shopify.respond("locations.json").respond("product-variants.json")
                .respond(429, Map.of("Retry-After", "2.0"), "throttled.json")
                .respond("inventory-set-quantities.json");

        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1);

        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
        assertThat(variables(3).path("idempotencyKey").asString())
                .isEqualTo(variables(2).path("idempotencyKey").asString());
    }

    @Test
    void waitsUntilTheCostBucketRefillsWhenThrottled() {
        shopify.respond("locations.json").respond("product-variants.json")
                .respond("throttled.json").respond("inventory-set-quantities.json");

        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1);

        // needs 10 points, has 4, gains 100 a second
        assertThat(sleeps).containsExactly(Duration.ofMillis(60));
    }

    @Test
    void persistentThrottlingIsAFailedPushForTheWorkerToRetry() {
        shopify.respond("locations.json").respond("product-variants.json")
                .respond("throttled.json").respond("throttled.json").respond("throttled.json");

        assertThatThrownBy(() -> client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1))
                .isInstanceOf(ChannelPushException.class)
                .hasMessageContaining("throttling");
        assertThat(sleeps).hasSize(ShopifyChannelClient.MAX_THROTTLE_RETRIES);
    }

    @Test
    void aLongRetryAfterIsLeftToTheWorkersBackoff() {
        shopify.respond("locations.json").respond("product-variants.json")
                .respond(429, Map.of("Retry-After", "60"), "throttled.json");

        assertThatThrownBy(() -> client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1))
                .isInstanceOf(ChannelPushException.class)
                .hasMessage("Shopify is throttling requests; retry in 60s");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void userErrorsFailThePushAndForgetAStaleInventoryItem() {
        shopify.respond("locations.json").respond("product-variants.json")
                .respond("inventory-set-quantities-invalid-item.json")
                .respond("product-variants.json").respond("inventory-set-quantities.json");

        assertThatThrownBy(() -> client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1))
                .isInstanceOf(ChannelPushException.class)
                .hasMessageContaining("INVALID_INVENTORY_ITEM");

        client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1);
        assertThat(query(3)).contains("productVariants");
    }

    @Test
    void aSkuShopifyDoesNotHaveIsAFailedPush() {
        shopify.respond("locations.json").respond("product-variants-empty.json");

        assertThatThrownBy(() -> client.pushStock(1, Channel.SHOPIFY, "NOPE-1", 3, 1))
                .isInstanceOf(ChannelPushException.class)
                .hasMessage("No Shopify variant has SKU NOPE-1");
    }

    @Test
    void serverErrorsAndDeadConnectionsAreFailedPushes() {
        shopify.respond(503, Map.of(), "invalid-token.json");
        assertThatThrownBy(() -> client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1))
                .isInstanceOf(ChannelPushException.class)
                .hasMessage("Shopify returned HTTP 503");

        shopify.close();
        assertThatThrownBy(() -> client.pushStock(1, Channel.SHOPIFY, "MUG-RED", 3, 1))
                .isInstanceOf(ChannelPushException.class)
                .hasMessageStartingWith("Shopify did not answer");
    }
}
