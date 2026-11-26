package com.stocksync.stocksync.order;

import com.stocksync.stocksync.inventory.InventoryRepository;
import com.stocksync.stocksync.product.Product;
import com.stocksync.stocksync.product.ProductNotFoundException;
import com.stocksync.stocksync.product.ProductRepository;
import com.stocksync.stocksync.sync.ChannelSyncRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderService {

    private final TransactionTemplate transactionTemplate;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final InventoryRepository inventoryRepository;
    private final ProductRepository productRepository;
    private final ChannelSyncRepository channelSync;

    public OrderService(PlatformTransactionManager transactionManager,
                        OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        InventoryRepository inventoryRepository,
                        ProductRepository productRepository,
                        ChannelSyncRepository channelSync) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.inventoryRepository = inventoryRepository;
        this.productRepository = productRepository;
        this.channelSync = channelSync;
    }

    /**
     * Reserves stock for every item or none. A repeated (channel, externalOrderId) returns the
     * first result with replay = true, so channels can safely retry.
     */
    public PlaceOrderResult placeOrder(String channel, String externalOrderId, List<ItemRequest> items, Long ownerId) {
        Optional<Order> existing = orderRepository.findByChannelAndExternalOrderIdAndOwnerId(channel, externalOrderId, ownerId);
        if (existing.isPresent()) {
            return new PlaceOrderResult(existing.get(), true);
        }

        for (ItemRequest item : items) {
            if (!productRepository.existsByIdAndOwnerId(item.productId(), ownerId)) {
                throw new ProductNotFoundException(item.productId());
            }
        }

        try {
            return new PlaceOrderResult(transactionTemplate.execute(status -> reserveAndSave(channel, externalOrderId, items, ownerId)), false);
        } catch (InsufficientStockException e) {
            try {
                return new PlaceOrderResult(orderRepository.saveAndFlush(newOrder(channel, externalOrderId, ownerId, OrderStatus.REJECTED)), false);
            } catch (DataIntegrityViolationException duplicate) {
                return replay(channel, externalOrderId, ownerId, duplicate);
            }
        } catch (DataIntegrityViolationException e) {
            return replay(channel, externalOrderId, ownerId, e);
        }
    }

    private Order reserveAndSave(String channel, String externalOrderId, List<ItemRequest> items, Long ownerId) {
        // Lock rows in a fixed order so two multi-item orders can't deadlock.
        List<ItemRequest> sorted = items.stream()
                .sorted(Comparator.comparingLong(ItemRequest::productId))
                .toList();

        for (ItemRequest item : sorted) {
            if (inventoryRepository.reserve(item.productId(), item.quantity()) == 0) {
                throw new InsufficientStockException(); // rolls back earlier reservations
            }
        }

        channelSync.markDirty(sorted.stream().map(ItemRequest::productId).toList());

        Order saved = orderRepository.saveAndFlush(newOrder(channel, externalOrderId, ownerId, OrderStatus.CONFIRMED));
        for (ItemRequest item : sorted) {
            OrderItem orderItem = new OrderItem();
            orderItem.setOrder(saved);
            Product product = new Product();
            product.setId(item.productId());
            orderItem.setProduct(product);
            orderItem.setQuantity(item.quantity());
            orderItemRepository.save(orderItem);
        }
        return saved;
    }

    // Another request with the same externalOrderId committed first.
    private PlaceOrderResult replay(String channel, String externalOrderId, Long ownerId, DataIntegrityViolationException cause) {
        Order order = orderRepository.findByChannelAndExternalOrderIdAndOwnerId(channel, externalOrderId, ownerId)
                .orElseThrow(() -> cause);
        return new PlaceOrderResult(order, true);
    }

    private static Order newOrder(String channel, String externalOrderId, Long ownerId, OrderStatus status) {
        Order order = new Order();
        order.setChannel(channel);
        order.setExternalOrderId(externalOrderId);
        order.setOwnerId(ownerId);
        order.setStatus(status);
        return order;
    }

    @Transactional(readOnly = true)
    public Order getOrder(Long id, Long ownerId) {
        return orderRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new OrderNotFoundException(id));
    }

    @Transactional
    public Order fulfill(Long id, Long ownerId) {
        return finish(id, ownerId, OrderStatus.FULFILLED);
    }

    @Transactional
    public Order cancel(Long id, Long ownerId) {
        return finish(id, ownerId, OrderStatus.CANCELLED);
    }

    private Order finish(Long id, Long ownerId, OrderStatus to) {
        if (orderRepository.finishConfirmed(id, ownerId, to.name()) == 0) {
            Order order = getOrder(id, ownerId);
            throw new OrderNotConfirmedException(id, order.getStatus());
        }
        List<OrderItem> items = orderItemRepository.findByOrderIdIn(List.of(id)).stream()
                .sorted(Comparator.comparingLong(item -> item.getProduct().getId()))
                .toList();
        for (OrderItem item : items) {
            Long productId = item.getProduct().getId();
            int rows = to == OrderStatus.FULFILLED
                    ? inventoryRepository.ship(productId, item.getQuantity())
                    : inventoryRepository.release(productId, item.getQuantity());
            if (rows == 0) {
                throw new IllegalStateException("Reserved stock missing for product " + productId);
            }
        }
        // Shipping lowers on-hand and reserved together, so only a cancel changes what's available.
        if (to == OrderStatus.CANCELLED) {
            channelSync.markDirty(items.stream().map(item -> item.getProduct().getId()).toList());
        }
        return getOrder(id, ownerId);
    }

    public record ItemRequest(Long productId, int quantity) {
    }

    public record PlaceOrderResult(Order order, boolean replay) {
    }
}
