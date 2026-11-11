package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class ApiIntegrationTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void createProductAndReadBack() throws Exception {
        String requestJson = objectMapper.writeValueAsString(new ProductRequest("SKU-1", "Widget", 100));

        var createResult = mockMvc.perform(post("/products")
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

        var getResult = mockMvc.perform(get("/products/" + created.id()))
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
        String requestJson = objectMapper.writeValueAsString(new ProductRequest("SKU-DUP", "Widget", 50));

        mockMvc.perform(post("/products")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/products")
                .contentType(MediaType.APPLICATION_JSON)
                .content(requestJson))
                .andExpect(status().isConflict());
    }
    @Test
    void orderConfirmedReturns201() throws Exception {
        String productJson = objectMapper.writeValueAsString(new ProductRequest("SKU-ORD", "Widget", 100));
        var productResult = mockMvc.perform(post("/products")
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
    }

    @Test
    void orderExceedingStockReturns409() throws Exception {
        String productJson = objectMapper.writeValueAsString(new ProductRequest("SKU-LOW", "Widget", 5));
        var productResult = mockMvc.perform(post("/products")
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
        String productJson = objectMapper.writeValueAsString(new ProductRequest("SKU-REPLAY", "Widget", 100));
        var productResult = mockMvc.perform(post("/products")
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
                .contentType(MediaType.APPLICATION_JSON)
                .content(orderJson))
                .andExpect(status().isCreated())
                .andReturn();
        OrderResponse firstOrder = objectMapper.readValue(
                firstResult.getResponse().getContentAsString(), OrderResponse.class);
        assertThat(firstOrder.status()).isEqualTo("CONFIRMED");

        var replayResult = mockMvc.perform(post("/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(orderJson))
                .andExpect(status().isOk())
                .andReturn();
        OrderResponse replayOrder = objectMapper.readValue(
                replayResult.getResponse().getContentAsString(), OrderResponse.class);
        assertThat(replayOrder.id()).isEqualTo(firstOrder.id());
        assertThat(replayOrder.status()).isEqualTo("CONFIRMED");

        var productGetResult = mockMvc.perform(get("/products/" + product.id()))
                .andExpect(status().isOk())
                .andReturn();
        ProductResponse fetchedProduct = objectMapper.readValue(
                productGetResult.getResponse().getContentAsString(), ProductResponse.class);
        assertThat(fetchedProduct.reserved()).isEqualTo(3);
        assertThat(fetchedProduct.available()).isEqualTo(97);
    }

    @Test
    void validationFailureReturns400WithFieldErrors() throws Exception {
        String invalidJson = objectMapper.writeValueAsString(new ProductRequest(null, "", -5));

        var result = mockMvc.perform(post("/products")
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
}