package com.stocksync.stocksync.shopify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.stocksync.stocksync.product.ProductRequest;
import com.stocksync.stocksync.product.ProductService;

@Testcontainers
@SpringBootTest(properties = {
        "stocksync.shopify.shop=test-store.myshopify.com",
        "stocksync.shopify.client-id=test-client-id",
        "stocksync.shopify.api-secret=" + ShopifyWebhookTests.SECRET,
        "stocksync.shopify.owner-email=shop-owner@example.com"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ShopifyWebhookTests {

    static final String SECRET = "test-webhook-secret";
    private static final String ORDER = FakeShopify.recorded("orders-create.json");
    private static final String ORDER_ID = "820982911946154508";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ProductService productService;

    private long ownerId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM unmatched_order_items");
        jdbc.update("DELETE FROM order_items");
        jdbc.update("DELETE FROM orders");
        jdbc.update("DELETE FROM inventory");
        jdbc.update("DELETE FROM products");
        jdbc.update("""
                INSERT INTO users (email, password_hash) VALUES ('shop-owner@example.com', 'hash')
                ON CONFLICT DO NOTHING""");
        ownerId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'shop-owner@example.com'", Long.class);
    }

    private long product(String sku, int onHand) {
        return productService.createProduct(new ProductRequest(sku, "IPod Nano", onHand), ownerId).id();
    }

    private int reserved(long productId) {
        return jdbc.queryForObject("SELECT reserved FROM inventory WHERE product_id = ?", Integer.class, productId);
    }

    private static String signature(String body) {
        return Base64.getEncoder().encodeToString(
                ShopifyWebhookController.sign(SECRET, body.getBytes(StandardCharsets.UTF_8)));
    }

    private ResultActions deliver(String body, String signature) throws Exception {
        var request = post("/webhooks/shopify/orders-create")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Shopify-Topic", "orders/create")
                .content(body);
        if (signature != null) {
            request.header("X-Shopify-Hmac-Sha256", signature);
        }
        return mockMvc.perform(request);
    }

    @Test
    void aSignedOrderReservesStockWithShopifysOrderIdAsTheExternalId() throws Exception {
        long red = product("IPOD2008RED", 5);
        long black = product("IPOD2008BLACK", 5);

        deliver(ORDER, signature(ORDER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.externalOrderId").value(ORDER_ID))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.replay").value(false))
                .andExpect(jsonPath("$.skippedSkus").isEmpty());

        assertThat(reserved(red)).isEqualTo(1);
        assertThat(reserved(black)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT channel FROM orders WHERE external_order_id = ?", String.class, ORDER_ID))
                .isEqualTo("SHOPIFY");
    }

    @Test
    void aBadOrMissingSignatureIsRejectedBeforeAnythingHappens() throws Exception {
        long red = product("IPOD2008RED", 5);
        String tampered = ORDER.replace("\"quantity\": 1", "\"quantity\": 5");

        deliver(tampered, signature(ORDER)).andExpect(status().isUnauthorized());
        deliver(ORDER, Base64.getEncoder().encodeToString(ShopifyWebhookController.sign("wrong-secret",
                ORDER.getBytes(StandardCharsets.UTF_8)))).andExpect(status().isUnauthorized());
        deliver(ORDER, "not base64!").andExpect(status().isUnauthorized());
        deliver(ORDER, null).andExpect(status().isUnauthorized());
        // a bad signature is checked before parsing, so even garbage gets a 401 rather than a 400
        deliver("{not json", "c2lnbmF0dXJl").andExpect(status().isUnauthorized());

        assertThat(reserved(red)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Integer.class)).isZero();
    }

    @Test
    void aRetriedDeliveryReturnsTheOriginalOrderAndReservesOnce() throws Exception {
        long red = product("IPOD2008RED", 5);
        product("IPOD2008BLACK", 5);

        String first = deliver(ORDER, signature(ORDER)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String orderId = first.replaceAll(".*\"orderId\":(\\d+).*", "$1");

        deliver(ORDER, signature(ORDER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(Long.parseLong(orderId)))
                .andExpect(jsonPath("$.replay").value(true));

        assertThat(reserved(red)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Integer.class)).isEqualTo(1);
    }

    @Test
    void unknownSkusAreRecordedAndSkipped() throws Exception {
        long red = product("IPOD2008RED", 5);

        deliver(ORDER, signature(ORDER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.skippedSkus[0]").value("IPOD2008BLACK"));
        deliver(ORDER, signature(ORDER)).andExpect(status().isOk());

        assertThat(reserved(red)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                "SELECT sku || ' x' || quantity FROM unmatched_order_items WHERE external_order_id = ?",
                String.class, ORDER_ID)).containsExactly("IPOD2008BLACK x2");
    }

    @Test
    void anOrderWithNoKnownSkuIsAcknowledgedWithoutPlacingAnything() throws Exception {
        deliver(ORDER, signature(ORDER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SKIPPED"))
                .andExpect(jsonPath("$.skippedSkus.length()").value(2));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders", Integer.class)).isZero();
    }

    @Test
    void anOrderThatCannotBeFilledIsAcknowledgedSoShopifyStopsRetrying() throws Exception {
        long red = product("IPOD2008RED", 0);
        product("IPOD2008BLACK", 5);

        deliver(ORDER, signature(ORDER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        assertThat(reserved(red)).isZero();
    }
}
