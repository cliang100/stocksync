package com.stocksync.stocksync.order;

import com.stocksync.stocksync.inventory.InventoryRepository;
import com.stocksync.stocksync.product.Product;
import com.stocksync.stocksync.product.ProductNotFoundException;
import com.stocksync.stocksync.product.ProductRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OrderService {

    private final TransactionTemplate transactionTemplate;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final InventoryRepository inventoryRepository;
    private final ProductRepository productRepository;

    public OrderService(PlatformTransactionManager transactionManager,
                        OrderRepository orderRepository,
                        OrderItemRepository orderItemRepository,
                        InventoryRepository inventoryRepository,
                        ProductRepository productRepository) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.inventoryRepository = inventoryRepository;
        this.productRepository = productRepository;
    }

    public Order placeOrder(String channel, String externalOrderId, List<ItemRequest> items, Long ownerId) {
        try {
            return transactionTemplate.execute(status -> {
                Optional<Order> existing = orderRepository.findByChannelAndExternalOrderIdAndOwnerId(channel, externalOrderId, ownerId);
                if (existing.isPresent()) {
                    return existing.get();
                }

                // Every item's product must belong to the caller.
                for (ItemRequest item : items) {
                    if (!productRepository.existsByIdAndOwnerId(item.productId(), ownerId)) {
                        throw new ProductNotFoundException(item.productId());
                    }
                }

                List<ItemRequest> sorted = items.stream()
                        .sorted(Comparator.comparingLong(ItemRequest::productId))
                        .toList();

                for (ItemRequest item : sorted) {
                    int rows = inventoryRepository.reserve(item.productId(), item.quantity());
                    if (rows == 0) {
                        status.setRollbackOnly();
                        throw new InsufficientStockException();
                    }
                }

                Order order = new Order();
                order.setChannel(channel);
                order.setExternalOrderId(externalOrderId);
                order.setOwnerId(ownerId);
                order.setStatus(OrderStatus.CONFIRMED);
                Order saved = orderRepository.saveAndFlush(order);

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
            });
        } catch (InsufficientStockException e) {
            return saveRejected(channel, externalOrderId, ownerId);
        } catch (DataIntegrityViolationException e) {
            return orderRepository.findByChannelAndExternalOrderIdAndOwnerId(channel, externalOrderId, ownerId)
                    .orElseThrow(() -> new IllegalStateException("Duplicate order not found after unique violation", e));
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    Order saveRejected(String channel, String externalOrderId, Long ownerId) {
        Order order = new Order();
        order.setChannel(channel);
        order.setExternalOrderId(externalOrderId);
        order.setOwnerId(ownerId);
        order.setStatus(OrderStatus.REJECTED);
        return orderRepository.save(order);
    }

    @Transactional(readOnly = true)
    public Optional<Order> findByChannelAndExternalOrderId(String channel, String externalOrderId, Long ownerId) {
        return orderRepository.findByChannelAndExternalOrderIdAndOwnerId(channel, externalOrderId, ownerId);
    }

    @Transactional(readOnly = true)
    public Order getOrder(Long id, Long ownerId) {
        return orderRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new OrderNotFoundException(id));
    }

    public record ItemRequest(Long productId, int quantity) {
    }
}