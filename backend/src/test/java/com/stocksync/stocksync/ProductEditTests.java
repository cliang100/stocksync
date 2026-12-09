package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.stocksync.stocksync.auth.LoginRequest;
import com.stocksync.stocksync.auth.SignupRequest;
import com.stocksync.stocksync.order.OrderItemRequest;
import com.stocksync.stocksync.order.PlaceOrderRequest;
import com.stocksync.stocksync.product.ProductRequest;

import tools.jackson.databind.ObjectMapper;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ProductEditTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    private static int userSeq;
    private String token;

    @BeforeEach
    void signUp() throws Exception {
        token = signUpAndLogin("editor" + userSeq++ + "@example.com");
    }

    private String signUpAndLogin(String email) throws Exception {
        send(post("/auth/signup"), null, new SignupRequest(email, "password123")).andExpect(status().isCreated());
        String body = send(post("/auth/login"), null, new LoginRequest(email, "password123"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("token").asString();
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String bearer, Object body) throws Exception {
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        return mockMvc.perform(request);
    }

    private long createProduct(String sku, int onHand) throws Exception {
        String body = send(post("/products"), token, new ProductRequest(sku, "Black mug", onHand))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asLong();
    }

    private long placeOrder(String externalId, long productId, int quantity) throws Exception {
        String body = send(post("/orders"), token, new PlaceOrderRequest("web", externalId,
                List.of(new OrderItemRequest(productId, quantity))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("id").asLong();
    }

    private int count(String sql, long productId) {
        return jdbc.queryForObject(sql, Integer.class, productId);
    }

    @Test
    void renamesAProductWithoutTouchingItsStock() throws Exception {
        long id = createProduct("MUG-EDIT-1", 7);

        send(patch("/products/" + id), token, Map.of("name", "Matte black mug"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Matte black mug"))
                .andExpect(jsonPath("$.sku").value("MUG-EDIT-1"))
                .andExpect(jsonPath("$.onHand").value(7));
    }

    @Test
    void aNewSkuIsPushedToConnectedChannels() throws Exception {
        long id = createProduct("MUG-EDIT-2", 7);
        jdbc.update("UPDATE channel_listings SET status = 'SYNCED' WHERE product_id = ?", id);
        jdbc.update("INSERT INTO channel_listings (product_id, channel, status) VALUES (?, 'AMAZON', 'SYNCED')", id);

        send(patch("/products/" + id), token, Map.of("sku", "MUG-EDIT-2B"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value("MUG-EDIT-2B"));

        assertThat(jdbc.queryForObject("SELECT status FROM channel_listings WHERE product_id = ?", String.class, id))
                .isEqualTo("PENDING");
    }

    @Test
    void changingToASkuAlreadyInUseIs409() throws Exception {
        createProduct("MUG-EDIT-3", 1);
        long id = createProduct("MUG-EDIT-4", 1);

        send(patch("/products/" + id), token, Map.of("sku", "MUG-EDIT-3"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("SKU already exists: MUG-EDIT-3"));
        send(get("/products/" + id), token, null).andExpect(jsonPath("$.sku").value("MUG-EDIT-4"));
    }

    @Test
    void aBlankFieldIsAValidationError() throws Exception {
        long id = createProduct("MUG-EDIT-5", 1);

        send(patch("/products/" + id), token, Map.of("sku", "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.sku").value("SKU must not be blank"));
    }

    @Test
    void anotherUsersProductCannotBeEditedOrDeleted() throws Exception {
        long id = createProduct("MUG-EDIT-6", 3);
        String other = signUpAndLogin("editor-other" + userSeq++ + "@example.com");

        send(patch("/products/" + id), other, Map.of("name", "Mine now")).andExpect(status().isNotFound());
        send(delete("/products/" + id), other, null).andExpect(status().isNotFound());
        send(get("/products/" + id), token, null).andExpect(jsonPath("$.name").value("Black mug"));
    }

    @Test
    void aProductWithOpenOrdersCannotBeDeleted() throws Exception {
        long id = createProduct("MUG-EDIT-7", 5);
        placeOrder("EDIT-7", id, 2);

        send(delete("/products/" + id), token, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Product " + id + " has open orders; fulfill or cancel them before deleting it"));
        send(get("/products/" + id), token, null).andExpect(jsonPath("$.reserved").value(2));
    }

    @Test
    void deletingRemovesTheProductItsStockAndListingsButKeepsPastOrders() throws Exception {
        long id = createProduct("MUG-EDIT-8", 5);
        jdbc.update("INSERT INTO channel_listings (product_id, channel) VALUES (?, 'EBAY')", id);
        long orderId = placeOrder("EDIT-8", id, 2);
        send(post("/orders/" + orderId + "/fulfill"), token, null).andExpect(status().isOk());

        send(delete("/products/" + id), token, null).andExpect(status().isNoContent());

        send(get("/products/" + id), token, null).andExpect(status().isNotFound());
        assertThat(count("SELECT count(*) FROM inventory WHERE product_id = ?", id)).isZero();
        assertThat(count("SELECT count(*) FROM channel_listings WHERE product_id = ?", id)).isZero();
        send(get("/orders/" + orderId), token, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].productId").doesNotExist());
        // the SKU is free again
        createProduct("MUG-EDIT-8", 1);
    }

    @Test
    void deletingAnUnknownProductIs404() throws Exception {
        send(delete("/products/999999"), token, null).andExpect(status().isNotFound());
    }
}
