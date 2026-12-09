package com.stocksync.stocksync.shopify;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.stocksync.stocksync.order.OrderService;
import com.stocksync.stocksync.product.Product;
import com.stocksync.stocksync.product.ProductRepository;
import com.stocksync.stocksync.sync.Channel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;

/** Turns a Shopify order into a StockSync order through the same idempotent path as {@code POST /orders}. */
@Service
public class ShopifyOrderImporter {

    public static final String CHANNEL = Channel.SHOPIFY.name();

    /** {@code placed} is null when no line item matched a product. */
    public record Result(String externalOrderId, OrderService.PlaceOrderResult placed, List<String> skippedSkus) {
    }

    private static final Logger log = LoggerFactory.getLogger(ShopifyOrderImporter.class);

    private final OrderService orders;
    private final ProductRepository products;
    private final NamedParameterJdbcTemplate jdbc;

    public ShopifyOrderImporter(OrderService orders, ProductRepository products, NamedParameterJdbcTemplate jdbc) {
        this.orders = orders;
        this.products = products;
        this.jdbc = jdbc;
    }

    public Result importOrder(long ownerId, JsonNode order) {
        String externalOrderId = order.path("id").asString("");

        Map<String, Integer> quantityBySku = new LinkedHashMap<>();
        for (JsonNode line : order.path("line_items")) {
            int quantity = line.path("quantity").asInt(0);
            if (quantity > 0) {
                quantityBySku.merge(line.path("sku").asString("").trim(), quantity, Integer::sum);
            }
        }
        Map<String, Long> productIdBySku = products.findByOwnerIdAndSkuIn(ownerId, quantityBySku.keySet()).stream()
                .collect(Collectors.toMap(Product::getSku, Product::getId, (a, b) -> a, LinkedHashMap::new));

        List<OrderService.ItemRequest> items = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        quantityBySku.forEach((sku, quantity) -> {
            Long productId = productIdBySku.get(sku);
            if (productId == null) {
                skipped.add(sku);
                recordUnmatched(ownerId, externalOrderId, sku, quantity);
            } else {
                items.add(new OrderService.ItemRequest(productId, quantity));
            }
        });
        if (!skipped.isEmpty()) {
            log.warn("Shopify order {} has items with unknown SKUs, skipped: {}", externalOrderId, skipped);
        }

        OrderService.PlaceOrderResult placed = items.isEmpty()
                ? null
                : orders.placeOrder(CHANNEL, externalOrderId, items, ownerId);
        return new Result(externalOrderId, placed, skipped);
    }

    private void recordUnmatched(long ownerId, String externalOrderId, String sku, int quantity) {
        jdbc.update("""
                INSERT INTO unmatched_order_items (owner_id, channel, external_order_id, sku, quantity)
                VALUES (:owner, :channel, :order, :sku, :quantity)
                ON CONFLICT DO NOTHING""",
                new MapSqlParameterSource("owner", ownerId).addValue("channel", CHANNEL)
                        .addValue("order", externalOrderId).addValue("sku", sku).addValue("quantity", quantity));
    }
}
