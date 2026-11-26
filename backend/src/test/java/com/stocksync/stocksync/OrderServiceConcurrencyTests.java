package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import com.stocksync.stocksync.order.Order;
import com.stocksync.stocksync.order.OrderNotConfirmedException;
import com.stocksync.stocksync.order.OrderRepository;
import com.stocksync.stocksync.order.OrderService;
import com.stocksync.stocksync.order.OrderStatus;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class OrderServiceConcurrencyTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    OrderService orderService;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    OrderRepository orderRepository;

    private static int userSeq;
    private Long ownerId;

    @BeforeEach
    void createOwner() {
        ownerId = jdbc.queryForObject(
                "INSERT INTO users (email, password_hash) VALUES (?, ?) RETURNING id",
                (rs, rowNum) -> rs.getLong(1), "owner" + userSeq++ + "@example.com", "hash");
    }

    @Test
    void concurrencyReservesExactlyTen() throws Exception {
        Long productId = insertProduct("SKU-CONC", "Widget");
        jdbc.update(
                "INSERT INTO inventory (product_id, on_hand, reserved, version) VALUES (?, ?, 0, 0)",
                productId, 10);

        int threads = 200;
        CountDownLatch latch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        List<Future<OrderService.PlaceOrderResult>> futures = new ArrayList<>(threads);

        for (int i = 0; i < threads; i++) {
            int index = i;
            futures.add(executor.submit(() -> {
                latch.await();
                return orderService.placeOrder("shopify", "EXT-CONC-" + index,
                        List.of(new OrderService.ItemRequest(productId, 1)), ownerId);
            }));
        }

        latch.countDown();
        executor.shutdown();
        executor.awaitTermination(60, TimeUnit.SECONDS);

        int confirmed = 0;
        int rejected = 0;
        for (var f : futures) {
            Order order = f.get().order();
            if (order.getStatus() == OrderStatus.CONFIRMED) {
                confirmed++;
            } else {
                rejected++;
            }
        }

        assertThat(confirmed).isEqualTo(10);
        assertThat(rejected).isEqualTo(190);

        Integer reserved = jdbc.queryForObject(
                "SELECT reserved FROM inventory WHERE product_id = ?",
                (rs, rowNum) -> rs.getInt(1), productId);
        assertThat(reserved).isEqualTo(10);
        assertThat(reserved).isLessThanOrEqualTo(10);
    }

    @Test
    void idempotentConcurrentCalls() throws Exception {
        Long productId = insertProduct("SKU-IDEMP", "Widget");
        jdbc.update(
                "INSERT INTO inventory (product_id, on_hand, reserved, version) VALUES (?, ?, 0, 0)",
                productId, 100);

        int threads = 50;
        CountDownLatch latch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        List<Future<OrderService.PlaceOrderResult>> futures = new ArrayList<>(threads);

        for (int i = 0; i < threads; i++) {
            futures.add(executor.submit(() -> {
                latch.await();
                return orderService.placeOrder("shopify", "EXT-IDEMP-1",
                        List.of(new OrderService.ItemRequest(productId, 2)), ownerId);
            }));
        }

        latch.countDown();
        executor.shutdown();
        executor.awaitTermination(60, TimeUnit.SECONDS);

        long firstPlacements = 0;
        for (var f : futures) {
            if (!f.get().replay()) {
                firstPlacements++;
            }
        }
        assertThat(firstPlacements).isEqualTo(1);

        Order order = orderRepository.findByChannelAndExternalOrderIdAndOwnerId("shopify", "EXT-IDEMP-1", ownerId)
                .orElseThrow();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);

        Integer reserved = jdbc.queryForObject(
                "SELECT reserved FROM inventory WHERE product_id = ?",
                (rs, rowNum) -> rs.getInt(1), productId);
        assertThat(reserved).isEqualTo(2);
    }

    @Test
    void multiItemInsufficientStockRollback() {
        Long product1Id = insertProduct("SKU-ROLL-1", "Widget 1");
        Long product2Id = insertProduct("SKU-ROLL-2", "Widget 2");
        jdbc.update(
                "INSERT INTO inventory (product_id, on_hand, reserved, version) VALUES (?, ?, 0, 0)",
                product1Id, 100);
        jdbc.update(
                "INSERT INTO inventory (product_id, on_hand, reserved, version) VALUES (?, ?, 0, 0)",
                product2Id, 0);

        Order order = orderService.placeOrder("shopify", "EXT-ROLL-1",
                List.of(
                        new OrderService.ItemRequest(product1Id, 5),
                        new OrderService.ItemRequest(product2Id, 5)
                ), ownerId).order();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.REJECTED);

        Integer reserved1 = jdbc.queryForObject(
                "SELECT reserved FROM inventory WHERE product_id = ?",
                (rs, rowNum) -> rs.getInt(1), product1Id);
        assertThat(reserved1).isEqualTo(0);

        Integer reserved2 = jdbc.queryForObject(
                "SELECT reserved FROM inventory WHERE product_id = ?",
                (rs, rowNum) -> rs.getInt(1), product2Id);
        assertThat(reserved2).isEqualTo(0);
    }

    @Test
    void concurrentFulfillAndCancelOnlyOneWins() throws Exception {
        Long productId = insertProduct("SKU-RACE", "Widget");
        jdbc.update("INSERT INTO inventory (product_id, on_hand, reserved, version) VALUES (?, ?, 0, 0)", productId, 100);

        for (int round = 0; round < 20; round++) {
            Long orderId = orderService.placeOrder("shopify", "EXT-RACE-" + round,
                    List.of(new OrderService.ItemRequest(productId, 1)), ownerId).order().getId();
            CountDownLatch latch = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(2);
            Future<Boolean> fulfill = executor.submit(() -> succeeds(latch, () -> orderService.fulfill(orderId, ownerId)));
            Future<Boolean> cancel = executor.submit(() -> succeeds(latch, () -> orderService.cancel(orderId, ownerId)));
            latch.countDown();
            executor.shutdown();
            assertThat(List.of(fulfill.get(), cancel.get())).as("round " + round).containsExactlyInAnyOrder(true, false);
        }

        Integer reserved = jdbc.queryForObject("SELECT reserved FROM inventory WHERE product_id = ?", Integer.class, productId);
        Integer onHand = jdbc.queryForObject("SELECT on_hand FROM inventory WHERE product_id = ?", Integer.class, productId);
        Integer fulfilled = jdbc.queryForObject("SELECT count(*) FROM orders WHERE owner_id = ? AND status = 'FULFILLED'", Integer.class, ownerId);
        assertThat(reserved).isZero();
        assertThat(onHand).isEqualTo(100 - fulfilled);
    }

    private static boolean succeeds(CountDownLatch latch, Runnable action) throws InterruptedException {
        latch.await();
        try {
            action.run();
            return true;
        } catch (OrderNotConfirmedException e) {
            return false;
        }
    }

    private Long insertProduct(String sku, String name) {
        return jdbc.queryForObject(
                "INSERT INTO products (sku, name, owner_id) VALUES (?, ?, ?) RETURNING id",
                (rs, rowNum) -> rs.getLong(1), sku, name, ownerId);
    }
}
