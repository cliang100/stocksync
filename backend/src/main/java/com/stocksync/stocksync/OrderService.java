package com.stocksync.stocksync;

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

    public Order placeOrder(String channel, String externalOrderId, List<ItemRequest> items) {
        try {
            return transactionTemplate.execute(status -> {
                Optional<Order> existing = orderRepository.findByChannelAndExternalOrderId(channel, externalOrderId);
                if (existing.isPresent()) {
                    return existing.get();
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
            return saveRejected(channel, externalOrderId);
        } catch (DataIntegrityViolationException e) {
            return orderRepository.findByChannelAndExternalOrderId(channel, externalOrderId)
                    .orElseThrow(() -> new IllegalStateException("Duplicate order not found after unique violation", e));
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

    @Transactional(readOnly = true)
    public Optional<Order> findByChannelAndExternalOrderId(String channel, String externalOrderId) {
        return orderRepository.findByChannelAndExternalOrderId(channel, externalOrderId);
    }

    @Transactional(readOnly = true)
    public Order getOrder(Long id) {
        return orderRepository.findById(id)
                .orElseThrow(() -> new OrderNotFoundException(id));
    }

    public record ItemRequest(Long productId, int quantity) {
    }
}