package com.stocksync.stocksync;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final InventoryRepository inventoryRepository;

    public OrderService(OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        InventoryRepository inventoryRepository) {
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.inventoryRepository = inventoryRepository;
    }

    public Order placeOrder(String channel, String externalOrderId, List<ItemRequest> items) {
        Optional<Order> existing = orderRepository.findByChannelAndExternalOrderId(channel, externalOrderId);
        if (existing.isPresent()) {
            return existing.get();
        }

        List<ItemRequest> sorted = items.stream()
                .sorted(Comparator.comparingLong(ItemRequest::productId))
                .toList();

        try {
            reserveAll(sorted);
        } catch (InsufficientStockException e) {
            return saveRejected(channel, externalOrderId);
        }

        try {
            return saveConfirmed(channel, externalOrderId, sorted);
        } catch (DataIntegrityViolationException e) {
            return orderRepository.findByChannelAndExternalOrderId(channel, externalOrderId)
                    .orElseThrow(() -> new IllegalStateException("Duplicate order not found after unique violation", e));
        }
    }

    @Transactional
    void reserveAll(List<ItemRequest> items) {
        for (ItemRequest item : items) {
            int rows = inventoryRepository.reserve(item.productId(), item.quantity());
            if (rows == 0) {
                throw new InsufficientStockException();
            }
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    Order saveRejected(String channel, String externalOrderId) {
        Order order = new Order();
        order.setChannel(channel);
        order.setExternalOrderId(externalOrderId);
        order.setStatus(OrderStatus.REJECTED);
        return orderRepository.save(order);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    Order saveConfirmed(String channel, String externalOrderId, List<ItemRequest> items) {
        Order order = new Order();
        order.setChannel(channel);
        order.setExternalOrderId(externalOrderId);
        order.setStatus(OrderStatus.CONFIRMED);
        Order saved = orderRepository.saveAndFlush(order);

        for (ItemRequest item : items) {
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

    public record ItemRequest(Long productId, int quantity) {
    }
}