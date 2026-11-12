package com.stocksync.stocksync.order;

import com.stocksync.stocksync.product.ProductRepository;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/orders")
public class OrderController {

    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final OrderItemRepository orderItemRepository;

    public OrderController(OrderService orderService,
                           OrderRepository orderRepository,
                           ProductRepository productRepository,
                           OrderItemRepository orderItemRepository) {
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.productRepository = productRepository;
        this.orderItemRepository = orderItemRepository;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> placeOrder(@AuthenticationPrincipal Jwt jwt,
                                                    @Valid @RequestBody PlaceOrderRequest request) {
        Long ownerId = ownerId(jwt);

        // Validate all productIds exist
        for (OrderItemRequest item : request.items()) {
            if (!productRepository.existsById(item.productId())) {
                return ResponseEntity.notFound().build();
            }
        }

        // Idempotent replay: return existing order with 200
        var existing = orderService.findByChannelAndExternalOrderId(request.channel(), request.externalOrderId(), ownerId);
        if (existing.isPresent()) {
            return ResponseEntity.ok(toResponse(existing.get()));
        }

        try {
            Order order = orderService.placeOrder(
                    request.channel(),
                    request.externalOrderId(),
                    request.items().stream()
                            .map(i -> new OrderService.ItemRequest(i.productId(), i.quantity()))
                            .toList(),
                    ownerId
            );

            if (order.getStatus() == OrderStatus.CONFIRMED) {
                return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(order));
            } else {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(toResponse(order));
            }
        } catch (Exception e) {
            // Race condition: another transaction inserted the same order first
            var replay = orderService.findByChannelAndExternalOrderId(request.channel(), request.externalOrderId(), ownerId);
            if (replay.isPresent()) {
                return ResponseEntity.ok(toResponse(replay.get()));
            }
            throw e;
        }
    }

    @GetMapping
    public List<OrderResponse> listOrders(@AuthenticationPrincipal Jwt jwt,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        Long ownerId = ownerId(jwt);
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        var orders = orderRepository.findAllByOwnerIdOrderByCreatedAtDesc(ownerId, pageable);
        return orders.getContent().stream()
                .map(this::toResponse)
                .toList();
    }

    @GetMapping("/{id}")
    public OrderResponse getOrder(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        Order order = orderService.getOrder(id, ownerId(jwt));
        return toResponse(order);
    }

    private Long ownerId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }

    private OrderResponse toResponse(Order order) {
        List<OrderItem> items = orderItemRepository.findByOrderId(order.getId());
        List<OrderItemResponse> itemResponses = items.stream()
                .map(item -> new OrderItemResponse(
                        item.getId(),
                        item.getProduct().getId(),
                        item.getQuantity()
                ))
                .toList();

        return new OrderResponse(
                order.getId(),
                order.getChannel(),
                order.getExternalOrderId(),
                order.getStatus().name(),
                order.getCreatedAt(),
                itemResponses
        );
    }
}