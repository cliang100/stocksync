package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.stocksync.stocksync.auth.LoginRequest;
import com.stocksync.stocksync.auth.LoginResponse;
import com.stocksync.stocksync.auth.SignupRequest;
import com.stocksync.stocksync.auth.SignupResponse;
import com.stocksync.stocksync.order.OrderItemRequest;
import com.stocksync.stocksync.order.OrderItemResponse;
import com.stocksync.stocksync.order.OrderResponse;
import com.stocksync.stocksync.order.PlaceOrderRequest;
import com.stocksync.stocksync.product.ProductRequest;
import com.stocksync.stocksync.product.ProductResponse;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ApiIntegrationTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void onlyTheFrontendOriginMayCallTheApi() throws Exception {
        mockMvc.perform(options("/products")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));
        mockMvc.perform(options("/products")
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void signupSuccessReturns201() throws Exception {
        String json = objectMapper.writeValueAsString(new SignupRequest("alice@example.com", "password123"));
        var result = mockMvc.perform(post("/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
                .andExpect(status().isCreated())
                .andReturn();
        SignupResponse response = objectMapper.readValue(
                result.getResponse().getContentAsString(), SignupResponse.class);
        assertThat(response.id()).isNotNull();
        assertThat(response.email()).isEqualTo("alice@example.com");
    }

    @Test
    void duplicateEmailReturns409() throws Exception {
        String json = objectMapper.writeValueAsString(new SignupRequest("bob@example.com", "password123"));
        mockMvc.perform(post("/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
                .andExpect(status().isConflict());
    }

    @Test
    void loginWithWrongPasswordReturns401() throws Exception {
        String signupJson = objectMapper.writeValueAsString(new SignupRequest("carol@example.com", "password123"));
        mockMvc.perform(post("/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(signupJson))
                .andExpect(status().isCreated());

        String loginJson = objectMapper.writeValueAsString(new LoginRequest("carol@example.com", "wrongpassword"));
        var result = mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson))
                .andExpect(status().isUnauthorized())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("Invalid email or password");
    }

    @Test
    void emailsAreCaseInsensitive() throws Exception {
        mockMvc.perform(post("/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new SignupRequest("Dana@Example.com", "password123"))))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new SignupRequest("dana@example.com", "password123"))))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new LoginRequest(" DANA@example.com ", "password123"))))
                .andExpect(status().isOk());
    }

    @Test
    void unknownEmailAndWrongPasswordLookTheSame() throws Exception {
        String body = mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new LoginRequest("nobody@example.com", "password123"))))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("Invalid email or password");
    }

    @Test
    void demoCreatesAnAccountAndSignsIn() throws Exception {
        String body = mockMvc.perform(post("/auth/demo"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String token = objectMapper.readValue(body, LoginResponse.class).token();
        mockMvc.perform(get("/products").headers(authHeaders(token))).andExpect(status().isOk());
        String account = mockMvc.perform(get("/account").headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true))
                .andReturn().getResponse().getContentAsString();
        String email = objectMapper.readTree(account).get("email").asString();
        // marked for DemoCleanup
        assertThat(jdbc.queryForObject("SELECT demo FROM users WHERE email = ?", Boolean.class, email)).isTrue();
    }

    @Test
    void unknownRouteReturns404NotAuthError() throws Exception {
        String token = signUpAndLogin("alice-404@example.com", "password123");
        mockMvc.perform(get("/nope").headers(authHeaders(token))).andExpect(status().isNotFound());
    }

    @Test
    void requestWithoutTokenReturns401() throws Exception {
        mockMvc.perform(get("/products")).andExpect(status().isUnauthorized());
    }

    private String signUpAndLogin(String email, String password) throws Exception {
        String signupJson = objectMapper.writeValueAsString(new SignupRequest(email, password));
        mockMvc.perform(post("/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(signupJson))
                .andExpect(status().isCreated());
        String loginJson = objectMapper.writeValueAsString(new LoginRequest(email, password));
        MvcResult loginResult = mockMvc.perform(post("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson))
                .andExpect(status().isOk())
                .andReturn();
        LoginResponse loginResponse = objectMapper.readValue(
                loginResult.getResponse().getContentAsString(), LoginResponse.class);
        return loginResponse.token();
    }

    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }

    private Long createProduct(String token, String sku, String name, int onHand) throws Exception {
        String json = objectMapper.writeValueAsString(new ProductRequest(sku, name, onHand));
        MvcResult result = mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(
                result.getResponse().getContentAsString(), ProductResponse.class).id();
    }

    @Test
    void createProductAndReadBack() throws Exception {
        String token = signUpAndLogin("alice-products@example.com", "password123");
        String requestJson = objectMapper.writeValueAsString(new ProductRequest("SKU-1", "Widget", 100));

        var createResult = mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
                .andExpect(status().isCreated())
                .andReturn();

        ProductResponse created = objectMapper.readValue(
                createResult.getResponse().getContentAsString(), ProductResponse.class);
        assertThat(created.sku()).isEqualTo("SKU-1");
        assertThat(created.name()).isEqualTo("Widget");
        assertThat(created.onHand()).isEqualTo(100);
        assertThat(created.reserved()).isEqualTo(0);
        assertThat(created.available()).isEqualTo(100);
        assertThat(created.id()).isNotNull();

        var getResult = mockMvc.perform(get("/products/" + created.id()).headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andReturn();

        ProductResponse fetched = objectMapper.readValue(
                getResult.getResponse().getContentAsString(), ProductResponse.class);
        assertThat(fetched.id()).isEqualTo(created.id());
        assertThat(fetched.sku()).isEqualTo("SKU-1");
        assertThat(fetched.available()).isEqualTo(100);
    }

    @Test
    void duplicateSkuReturns409() throws Exception {
        String token = signUpAndLogin("alice-dup@example.com", "password123");
        String requestJson = objectMapper.writeValueAsString(new ProductRequest("SKU-DUP", "Widget", 50));

        mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
                .andExpect(status().isConflict());
    }

    @Test
    void orderConfirmedReturns201() throws Exception {
        String token = signUpAndLogin("alice-orders@example.com", "password123");
        String productJson = objectMapper.writeValueAsString(new ProductRequest("SKU-ORD", "Widget", 100));
        var productResult = mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(productJson))
                .andExpect(status().isCreated())
                .andReturn();
        ProductResponse product = objectMapper.readValue(
                productResult.getResponse().getContentAsString(), ProductResponse.class);

        PlaceOrderRequest orderRequest = new PlaceOrderRequest(
                "shopify",
                "EXT-ORD-1",
                List.of(new OrderItemRequest(product.id(), 5))
        );
        String orderJson = objectMapper.writeValueAsString(orderRequest);

        var result = mockMvc.perform(post("/orders")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(orderJson))
                .andExpect(status().isCreated())
                .andReturn();

        OrderResponse order = objectMapper.readValue(
                result.getResponse().getContentAsString(), OrderResponse.class);
        assertThat(order.status()).isEqualTo("CONFIRMED");
        assertThat(order.channel()).isEqualTo("shopify");
        assertThat(order.externalOrderId()).isEqualTo("EXT-ORD-1");
        assertThat(order.items()).hasSize(1);
        assertThat(order.items().get(0).quantity()).isEqualTo(5);
        assertThat(order.createdAt()).isNotNull();
    }

    @Test
    void orderExceedingStockReturns409() throws Exception {
        String token = signUpAndLogin("alice-low@example.com", "password123");
        String productJson = objectMapper.writeValueAsString(new ProductRequest("SKU-LOW", "Widget", 5));
        var productResult = mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(productJson))
                .andExpect(status().isCreated())
                .andReturn();
        ProductResponse product = objectMapper.readValue(
                productResult.getResponse().getContentAsString(), ProductResponse.class);

        PlaceOrderRequest orderRequest = new PlaceOrderRequest(
                "shopify",
                "EXT-LOW-1",
                List.of(new OrderItemRequest(product.id(), 10))
        );
        String orderJson = objectMapper.writeValueAsString(orderRequest);

        var result = mockMvc.perform(post("/orders")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(orderJson))
                .andExpect(status().isConflict())
                .andReturn();

        OrderResponse order = objectMapper.readValue(
                result.getResponse().getContentAsString(), OrderResponse.class);
        assertThat(order.status()).isEqualTo("REJECTED");
    }

    @Test
    void replayedExternalOrderIdReturns200NoExtraReservation() throws Exception {
        String token = signUpAndLogin("alice-replay@example.com", "password123");
        String productJson = objectMapper.writeValueAsString(new ProductRequest("SKU-REPLAY", "Widget", 100));
        var productResult = mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(productJson))
                .andExpect(status().isCreated())
                .andReturn();
        ProductResponse product = objectMapper.readValue(
                productResult.getResponse().getContentAsString(), ProductResponse.class);

        PlaceOrderRequest orderRequest = new PlaceOrderRequest(
                "shopify",
                "EXT-REPLAY-1",
                List.of(new OrderItemRequest(product.id(), 3))
        );
        String orderJson = objectMapper.writeValueAsString(orderRequest);

        var firstResult = mockMvc.perform(post("/orders")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(orderJson))
                .andExpect(status().isCreated())
                .andReturn();
        OrderResponse firstOrder = objectMapper.readValue(
                firstResult.getResponse().getContentAsString(), OrderResponse.class);
        assertThat(firstOrder.status()).isEqualTo("CONFIRMED");

        var replayResult = mockMvc.perform(post("/orders")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(orderJson))
                .andExpect(status().isOk())
                .andReturn();
        OrderResponse replayOrder = objectMapper.readValue(
                replayResult.getResponse().getContentAsString(), OrderResponse.class);
        assertThat(replayOrder.id()).isEqualTo(firstOrder.id());
        assertThat(replayOrder.status()).isEqualTo("CONFIRMED");

        var productGetResult = mockMvc.perform(get("/products/" + product.id()).headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andReturn();
        ProductResponse fetchedProduct = objectMapper.readValue(
                productGetResult.getResponse().getContentAsString(), ProductResponse.class);
        assertThat(fetchedProduct.reserved()).isEqualTo(3);
        assertThat(fetchedProduct.available()).isEqualTo(97);
    }

    @Test
    void validationFailureReturns400WithFieldErrors() throws Exception {
        String token = signUpAndLogin("alice-validation@example.com", "password123");
        String invalidJson = objectMapper.writeValueAsString(new ProductRequest(null, "", -5));

        var result = mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("fieldErrors");
        assertThat(body).contains("sku");
        assertThat(body).contains("name");
        assertThat(body).contains("onHand");
    }

    private MvcResult placeOrder(String token, String externalOrderId, List<OrderItemRequest> items, int expectedStatus) throws Exception {
        String json = objectMapper.writeValueAsString(new PlaceOrderRequest("shopify", externalOrderId, items));
        return mockMvc.perform(post("/orders")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json))
                .andExpect(status().is(expectedStatus))
                .andReturn();
    }

    @Test
    void orderItemsAreValidated() throws Exception {
        String token = signUpAndLogin("alice-items@example.com", "password123");
        Long productId = createProduct(token, "SKU-ITEMS", "Widget", 10);

        String body = placeOrder(token, "EXT-ITEMS-1", List.of(new OrderItemRequest(productId, null)), 400)
                .getResponse().getContentAsString();
        assertThat(body).contains("items[0].quantity");

        placeOrder(token, "EXT-ITEMS-2", List.of(new OrderItemRequest(null, 1)), 400);
        placeOrder(token, "EXT-ITEMS-3", List.of(new OrderItemRequest(productId, 0)), 400);
    }

    @Test
    void orderForAnotherUsersProductReturns404() throws Exception {
        String tokenA = signUpAndLogin("owner-a-items@example.com", "password123");
        Long productIdA = createProduct(tokenA, "SKU-OWNED", "Widget", 10);
        String tokenB = signUpAndLogin("owner-b-items@example.com", "password123");

        placeOrder(tokenB, "EXT-STEAL-1", List.of(new OrderItemRequest(productIdA, 1)), 404);

        var product = objectMapper.readValue(mockMvc.perform(get("/products/" + productIdA).headers(authHeaders(tokenA)))
                .andReturn().getResponse().getContentAsString(), ProductResponse.class);
        assertThat(product.reserved()).isZero();
    }

    @Test
    void replayedRejectedOrderReturns200WithOriginalOutcome() throws Exception {
        String token = signUpAndLogin("alice-rejected-replay@example.com", "password123");
        Long productId = createProduct(token, "SKU-REJ", "Widget", 1);
        var items = List.of(new OrderItemRequest(productId, 5));

        placeOrder(token, "EXT-REJ-1", items, 409);
        var replay = objectMapper.readValue(placeOrder(token, "EXT-REJ-1", items, 200)
                .getResponse().getContentAsString(), OrderResponse.class);
        assertThat(replay.status()).isEqualTo("REJECTED");
    }

    @Test
    void listOrdersIncludesItemsNewestFirst() throws Exception {
        String token = signUpAndLogin("alice-list@example.com", "password123");
        Long productId = createProduct(token, "SKU-LIST", "Widget", 10);
        placeOrder(token, "EXT-LIST-1", List.of(new OrderItemRequest(productId, 1)), 201);
        placeOrder(token, "EXT-LIST-2", List.of(new OrderItemRequest(productId, 2)), 201);

        OrderResponse[] orders = objectMapper.readValue(mockMvc.perform(get("/orders?size=1000").headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), OrderResponse[].class);
        assertThat(orders).extracting(OrderResponse::externalOrderId).containsExactly("EXT-LIST-2", "EXT-LIST-1");
        assertThat(orders[0].items()).singleElement().extracting(OrderItemResponse::quantity).isEqualTo(2);
    }

    @Test
    void ordersArePagedNewestFirst() throws Exception {
        String token = signUpAndLogin("alice-pages@example.com", "password123");
        Long productId = createProduct(token, "SKU-PAGES", "Widget", 10);
        for (int i = 1; i <= 5; i++) {
            placeOrder(token, "EXT-PAGES-" + i, List.of(new OrderItemRequest(productId, 1)), 201);
        }

        mockMvc.perform(get("/orders?page=1&size=2").headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].externalOrderId").value(contains("EXT-PAGES-3", "EXT-PAGES-2")));
        mockMvc.perform(get("/orders?page=2&size=2").headers(authHeaders(token)))
                .andExpect(jsonPath("$[*].externalOrderId").value(contains("EXT-PAGES-1")));
    }

    @Test
    void orderCountsCoverEveryOrderAndOnlyTheOwnersOrders() throws Exception {
        String token = signUpAndLogin("alice-counts@example.com", "password123");
        Long productId = createProduct(token, "SKU-COUNTS", "Widget", 60);
        for (int i = 1; i <= 55; i++) {
            placeOrder(token, "EXT-COUNTS-" + i, List.of(new OrderItemRequest(productId, 1)), 201);
        }
        placeOrder(token, "EXT-COUNTS-BIG", List.of(new OrderItemRequest(productId, 50)), 409);
        mockMvc.perform(post("/orders/" + newestConfirmedOrderId(token) + "/fulfill").headers(authHeaders(token)))
                .andExpect(status().isOk());

        String other = signUpAndLogin("mallory-counts@example.com", "password123");
        Long otherProduct = createProduct(other, "SKU-COUNTS", "Widget", 5);
        placeOrder(other, "EXT-COUNTS-1", List.of(new OrderItemRequest(otherProduct, 1)), 201);

        mockMvc.perform(get("/orders/counts").headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.CONFIRMED").value(54))
                .andExpect(jsonPath("$.FULFILLED").value(1))
                .andExpect(jsonPath("$.REJECTED").value(1))
                .andExpect(jsonPath("$.CANCELLED").value(0));
    }

    private long newestConfirmedOrderId(String token) throws Exception {
        OrderResponse[] orders = objectMapper.readValue(mockMvc.perform(get("/orders?size=5").headers(authHeaders(token)))
                .andReturn().getResponse().getContentAsString(), OrderResponse[].class);
        return Arrays.stream(orders).filter(o -> o.status().equals("CONFIRMED")).findFirst().orElseThrow().id();
    }

    @Test
    void stockCannotDropBelowReserved() throws Exception {
        String token = signUpAndLogin("alice-stock@example.com", "password123");
        Long productId = createProduct(token, "SKU-STOCK", "Widget", 10);
        placeOrder(token, "EXT-STOCK-1", List.of(new OrderItemRequest(productId, 4)), 201);

        mockMvc.perform(put("/products/" + productId + "/stock")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"onHand\": 3}"))
                .andExpect(status().isConflict());

        var result = mockMvc.perform(put("/products/" + productId + "/stock")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"onHand\": 25}"))
                .andExpect(status().isOk())
                .andReturn();
        ProductResponse product = objectMapper.readValue(result.getResponse().getContentAsString(), ProductResponse.class);
        assertThat(product.onHand()).isEqualTo(25);
        assertThat(product.available()).isEqualTo(21);
    }

    @Test
    void listProductsOnlyShowsOwnProducts() throws Exception {
        String tokenA = signUpAndLogin("lister-a@example.com", "password123");
        createProduct(tokenA, "SKU-LA", "Mine", 5);
        String tokenB = signUpAndLogin("lister-b@example.com", "password123");
        createProduct(tokenB, "SKU-LB", "Theirs", 7);

        ProductResponse[] products = objectMapper.readValue(mockMvc.perform(get("/products").headers(authHeaders(tokenA)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), ProductResponse[].class);
        assertThat(products).extracting(ProductResponse::sku).containsExactly("SKU-LA");
        assertThat(products[0].onHand()).isEqualTo(5);
    }

    private ProductResponse getProduct(String token, Long id) throws Exception {
        return objectMapper.readValue(mockMvc.perform(get("/products/" + id).headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), ProductResponse.class);
    }

    @Test
    void fulfillShipsReservedStock() throws Exception {
        String token = signUpAndLogin("alice-fulfill@example.com", "password123");
        Long productId = createProduct(token, "SKU-SHIP", "Widget", 10);
        OrderResponse order = objectMapper.readValue(placeOrder(token, "EXT-SHIP-1", List.of(new OrderItemRequest(productId, 4)), 201)
                .getResponse().getContentAsString(), OrderResponse.class);

        var result = mockMvc.perform(post("/orders/" + order.id() + "/fulfill").headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andReturn();
        OrderResponse fulfilled = objectMapper.readValue(result.getResponse().getContentAsString(), OrderResponse.class);
        assertThat(fulfilled.status()).isEqualTo("FULFILLED");
        assertThat(fulfilled.updatedAt()).isNotNull();

        ProductResponse product = getProduct(token, productId);
        assertThat(product.onHand()).isEqualTo(6);
        assertThat(product.reserved()).isZero();

        mockMvc.perform(post("/orders/" + order.id() + "/fulfill").headers(authHeaders(token)))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/orders/" + order.id() + "/cancel").headers(authHeaders(token)))
                .andExpect(status().isConflict());
    }

    @Test
    void cancelReleasesReservation() throws Exception {
        String token = signUpAndLogin("alice-cancel@example.com", "password123");
        Long productId = createProduct(token, "SKU-CANCEL", "Widget", 10);
        OrderResponse order = objectMapper.readValue(placeOrder(token, "EXT-CANCEL-1", List.of(new OrderItemRequest(productId, 4)), 201)
                .getResponse().getContentAsString(), OrderResponse.class);

        String tokenB = signUpAndLogin("mallory-cancel@example.com", "password123");
        mockMvc.perform(post("/orders/" + order.id() + "/cancel").headers(authHeaders(tokenB)))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/orders/" + order.id() + "/cancel").headers(authHeaders(token)))
                .andExpect(status().isOk());
        ProductResponse product = getProduct(token, productId);
        assertThat(product.onHand()).isEqualTo(10);
        assertThat(product.reserved()).isZero();
    }

    @Test
    void channelEndpointsConnectAndListProducts() throws Exception {
        String token = signUpAndLogin("alice-channels@example.com", "password123");
        jdbc.update("UPDATE users SET email_verified_at = NOW() WHERE email = ?", "alice-channels@example.com");
        Long productId = createProduct(token, "SKU-CH", "Widget", 3);

        mockMvc.perform(put("/channels/SHOPIFY").headers(authHeaders(token))).andExpect(status().isNoContent());
        mockMvc.perform(put("/channels/MYSPACE").headers(authHeaders(token))).andExpect(status().isBadRequest());

        String channels = mockMvc.perform(get("/channels").headers(authHeaders(token)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(channels).contains("{\"channel\":\"SHOPIFY\",\"connected\":true,\"synced\":0,\"pending\":1,\"failed\":0}");

        ProductResponse product = getProduct(token, productId);
        assertThat(product.listings()).singleElement().satisfies(l -> {
            assertThat(l.channel()).isEqualTo("SHOPIFY");
            assertThat(l.status()).isEqualTo("PENDING");
        });
    }

    @Test
    void malformedRequestsReturn400() throws Exception {
        String token = signUpAndLogin("alice-malformed@example.com", "password123");

        var result = mockMvc.perform(post("/products")
                .headers(authHeaders(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"))
                .andExpect(status().isBadRequest())
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).contains("Malformed request body");

        mockMvc.perform(get("/products/abc").headers(authHeaders(token)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void userAGetUserBProductReturns404() throws Exception {
        String tokenA = signUpAndLogin("userA@example.com", "password123");
        Long productIdA = createProduct(tokenA, "SKU-A", "Product A", 100);

        String tokenB = signUpAndLogin("userB@example.com", "password123");

        mockMvc.perform(get("/products/" + productIdA).headers(authHeaders(tokenB)))
                .andExpect(status().isNotFound());
    }

    @Test
    void userAGetUserBOrderReturns404() throws Exception {
        String tokenA = signUpAndLogin("userA-orders@example.com", "password123");
        Long productIdA = createProduct(tokenA, "SKU-A-ORD", "Product A", 100);

        PlaceOrderRequest orderRequest = new PlaceOrderRequest(
                "shopify",
                "EXT-A-1",
                List.of(new OrderItemRequest(productIdA, 1))
        );
        String orderJson = objectMapper.writeValueAsString(orderRequest);
        var orderResult = mockMvc.perform(post("/orders")
                .headers(authHeaders(tokenA))
                .contentType(MediaType.APPLICATION_JSON)
                .content(orderJson))
                .andExpect(status().isCreated())
                .andReturn();
        OrderResponse orderA = objectMapper.readValue(
                orderResult.getResponse().getContentAsString(), OrderResponse.class);

        String tokenB = signUpAndLogin("userB-orders@example.com", "password123");

        mockMvc.perform(get("/orders/" + orderA.id()).headers(authHeaders(tokenB)))
                .andExpect(status().isNotFound());
    }
}
