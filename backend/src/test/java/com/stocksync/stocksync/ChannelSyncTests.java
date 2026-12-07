package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.stocksync.stocksync.order.OrderService;
import com.stocksync.stocksync.product.ProductRequest;
import com.stocksync.stocksync.product.ProductService;
import com.stocksync.stocksync.sync.Channel;
import com.stocksync.stocksync.sync.ChannelPushException;
import com.stocksync.stocksync.sync.ChannelSyncRepository;
import com.stocksync.stocksync.sync.ChannelSyncService;
import com.stocksync.stocksync.sync.MockChannelClient;
import com.stocksync.stocksync.sync.SyncWorker;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class ChannelSyncTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ProductService productService;

    @Autowired
    OrderService orderService;

    @Autowired
    ChannelSyncService channels;

    @Autowired
    ChannelSyncRepository repository;

    @Autowired
    SyncWorker worker;

    @MockitoSpyBean
    MockChannelClient client;

    private static int userSeq;
    private long ownerId;

    @BeforeEach
    void setUp() {
        // listings left over from other tests would be claimed too
        jdbc.update("UPDATE channel_listings SET status = 'SYNCED'");
        reset(client);
        ownerId = jdbc.queryForObject("INSERT INTO users (email, password_hash) VALUES (?, 'hash') RETURNING id",
                Long.class, "sync" + userSeq++ + "@example.com");
    }

    private long createProduct(String sku, int onHand) {
        return productService.createProduct(new ProductRequest(sku, "Widget", onHand), ownerId).id();
    }

    private String status(long productId, Channel channel) {
        return jdbc.queryForObject("SELECT status FROM channel_listings WHERE product_id = ? AND channel = ?",
                String.class, productId, channel.name());
    }

    @Test
    void connectingAChannelPushesEveryProduct() {
        long productId = createProduct("SKU-SYNC-1", 12);
        channels.connect(ownerId, Channel.SHOPIFY);
        assertThat(status(productId, Channel.SHOPIFY)).isEqualTo("PENDING");

        assertThat(worker.runOnce()).isEqualTo(1);

        assertThat(status(productId, Channel.SHOPIFY)).isEqualTo("SYNCED");
        assertThat(client.quantity(ownerId, Channel.SHOPIFY, "SKU-SYNC-1")).isEqualTo(12);
    }

    @Test
    void newProductsAndOrdersReachConnectedChannels() {
        channels.connect(ownerId, Channel.AMAZON);
        channels.connect(ownerId, Channel.EBAY);
        long productId = createProduct("SKU-SYNC-2", 10);
        worker.runOnce();

        orderService.placeOrder("web", "EXT-SYNC-2", List.of(new OrderService.ItemRequest(productId, 3)), ownerId);
        assertThat(status(productId, Channel.AMAZON)).isEqualTo("PENDING");
        worker.runOnce();

        assertThat(client.quantity(ownerId, Channel.AMAZON, "SKU-SYNC-2")).isEqualTo(7);
        assertThat(client.quantity(ownerId, Channel.EBAY, "SKU-SYNC-2")).isEqualTo(7);
    }

    @Test
    void changesDuringAPushAreSentAgain() {
        long productId = createProduct("SKU-SYNC-3", 10);
        channels.connect(ownerId, Channel.SHOPIFY);

        var claim = repository.claimDue(10, Duration.ofSeconds(30)).getFirst();
        productService.updateStock(productId, ownerId, 4); // lands while the push is in flight
        repository.recordSuccess(claim);
        assertThat(status(productId, Channel.SHOPIFY)).isEqualTo("PENDING");

        worker.runOnce();
        assertThat(status(productId, Channel.SHOPIFY)).isEqualTo("SYNCED");
        assertThat(client.quantity(ownerId, Channel.SHOPIFY, "SKU-SYNC-3")).isEqualTo(4);
    }

    @Test
    void manyChangesCollapseIntoOnePush() {
        long productId = createProduct("SKU-SYNC-4", 10);
        channels.connect(ownerId, Channel.SHOPIFY);
        for (int onHand = 11; onHand <= 20; onHand++) {
            productService.updateStock(productId, ownerId, onHand);
        }

        worker.runOnce();

        verify(client, times(1)).pushStock(eq(ownerId), eq(Channel.SHOPIFY), eq("SKU-SYNC-4"), anyInt(), anyLong());
        assertThat(client.quantity(ownerId, Channel.SHOPIFY, "SKU-SYNC-4")).isEqualTo(20);
    }

    @Test
    void failuresRetryAndEventuallyGiveUp() {
        long productId = createProduct("SKU-SYNC-5", 10);
        channels.connect(ownerId, Channel.EBAY);
        doThrow(new ChannelPushException("down")).when(client)
                .pushStock(anyLong(), eq(Channel.EBAY), anyString(), anyInt(), anyLong());

        for (int i = 0; i < SyncWorker.MAX_ATTEMPTS; i++) {
            jdbc.update("UPDATE channel_listings SET next_attempt_at = NOW() WHERE product_id = ?", productId);
            worker.runOnce();
        }
        assertThat(status(productId, Channel.EBAY)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("SELECT last_error FROM channel_listings WHERE product_id = ?", String.class, productId))
                .isEqualTo("down");

        reset(client);
        assertThat(channels.retryFailed(ownerId, Channel.EBAY)).isEqualTo(1);
        worker.runOnce();
        assertThat(status(productId, Channel.EBAY)).isEqualTo("SYNCED");
    }

    @Test
    void unexpectedErrorsCountAsFailedAttempts() {
        long broken = createProduct("SKU-SYNC-8", 5);
        long fine = createProduct("SKU-SYNC-9", 5);
        channels.connect(ownerId, Channel.SHOPIFY);
        doThrow(new IllegalStateException("bug in the client")).when(client)
                .pushStock(anyLong(), eq(Channel.SHOPIFY), eq("SKU-SYNC-8"), anyInt(), anyLong());

        assertThat(worker.runOnce()).isEqualTo(2);

        assertThat(status(fine, Channel.SHOPIFY)).isEqualTo("SYNCED");
        assertThat(jdbc.queryForMap("SELECT status, attempts, last_error FROM channel_listings WHERE product_id = ?", broken))
                .containsEntry("status", "PENDING")
                .containsEntry("attempts", 1)
                .containsEntry("last_error", "Unexpected error");
    }

    @Test
    void parallelWorkersPushEachListingOnce() throws Exception {
        channels.connect(ownerId, Channel.SHOPIFY);
        for (int i = 0; i < 40; i++) {
            createProduct("SKU-PAR-" + i, i);
        }

        try (var executor = Executors.newFixedThreadPool(4)) {
            List<Future<Integer>> runs = List.of(
                    executor.submit(worker::runOnce), executor.submit(worker::runOnce),
                    executor.submit(worker::runOnce), executor.submit(worker::runOnce));
            int claimed = 0;
            for (var run : runs) {
                claimed += run.get();
            }
            assertThat(claimed).isEqualTo(40);
        }
        verify(client, times(40)).pushStock(eq(ownerId), eq(Channel.SHOPIFY), anyString(), anyInt(), anyLong());
    }

    @Test
    void disconnectRemovesListings() {
        long productId = createProduct("SKU-SYNC-6", 5);
        channels.connect(ownerId, Channel.AMAZON);
        channels.disconnect(ownerId, Channel.AMAZON);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM channel_listings WHERE product_id = ?", Integer.class, productId))
                .isZero();
        assertThat(channels.summaries(ownerId)).allMatch(s -> !s.connected());
    }

    @Test
    void backoffDoublesUpToFiveMinutes() {
        assertThat(SyncWorker.backoff(1)).isEqualTo(Duration.ofSeconds(2));
        assertThat(SyncWorker.backoff(3)).isEqualTo(Duration.ofSeconds(8));
        assertThat(SyncWorker.backoff(20)).isEqualTo(Duration.ofMinutes(5));
    }
}
