package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.stocksync.stocksync.order.OrderService;
import com.stocksync.stocksync.product.ProductRequest;
import com.stocksync.stocksync.product.ProductService;
import com.stocksync.stocksync.sync.Channel;
import com.stocksync.stocksync.sync.ChannelSyncService;
import com.stocksync.stocksync.user.DemoCleanup;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class DemoCleanupTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DemoCleanup cleanup;

    @Autowired
    ProductService productService;

    @Autowired
    OrderService orderService;

    @Autowired
    ChannelSyncService channels;

    @Test
    void deletesDayOldDemoAccountsWithEverythingInThem() {
        long oldDemo = account("old@demo.stocksync.dev", true, "2 days");
        long newDemo = account("new@demo.stocksync.dev", true, "1 hour");
        long oldReal = account("old@example.com", false, "2 days");
        for (long owner : new long[] {oldDemo, newDemo, oldReal}) {
            channels.connect(owner, Channel.SHOPIFY);
            long product = productService.createProduct(new ProductRequest("MUG", "Mug", 5), owner).id();
            orderService.placeOrder("shopify", "SHOPIFY-1", List.of(new OrderService.ItemRequest(product, 1)), owner);
        }

        assertThat(cleanup.deleteCreatedBefore(OffsetDateTime.now().minusDays(1))).isEqualTo(1);

        assertThat(rows("users", "id", oldDemo)).isZero();
        assertThat(rows("products", "owner_id", oldDemo)).isZero();
        assertThat(rows("orders", "owner_id", oldDemo)).isZero();
        assertThat(rows("channel_connections", "owner_id", oldDemo)).isZero();
        for (long kept : new long[] {newDemo, oldReal}) {
            assertThat(rows("users", "id", kept)).isOne();
            assertThat(rows("products", "owner_id", kept)).isOne();
            assertThat(rows("orders", "owner_id", kept)).isOne();
        }
    }

    private long account(String email, boolean demo, String age) {
        return jdbc.queryForObject("""
                INSERT INTO users (email, password_hash, demo, created_at)
                VALUES (?, 'hash', ?, NOW() - ?::interval) RETURNING id""", Long.class, email, demo, age);
    }

    private int rows(String table, String column, long id) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, id);
    }
}
