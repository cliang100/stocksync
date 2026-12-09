package com.stocksync.stocksync.order;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.validation.Valid;

import org.springframework.data.domain.PageRequest;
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

    private static final int MAX_PAGE_SIZE = 100;

    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;

    public OrderController(OrderService orderService,
                           OrderRepository orderRepository,
                           OrderItemRepository orderItemRepository) {
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
    }

    /** 201 when stock was reserved, 409 when it was rejected, 200 when this order was already placed. */
    @PostMapping
    public ResponseEntity<OrderResponse> placeOrder(@AuthenticationPrincipal Jwt jwt,
                                                    @Valid @RequestBody PlaceOrderRequest request) {
        var result = orderService.placeOrder(
                request.channel(),
                request.externalOrderId(),
                request.items().stream()
                        .map(i -> new OrderService.ItemRequest(i.productId(), i.quantity()))
                        .toList(),
                ownerId(jwt));

        HttpStatus status;
        if (result.replay()) {
            status = HttpStatus.OK;
        } else if (result.order().getStatus() == OrderStatus.CONFIRMED) {
            status = HttpStatus.CREATED;
        } else {
            status = HttpStatus.CONFLICT;
        }
        return ResponseEntity.status(status).body(toResponses(List.of(result.order())).get(0));
    }

    @GetMapping
    public List<OrderResponse> listOrders(@AuthenticationPrincipal Jwt jwt,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        var pageable = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, MAX_PAGE_SIZE));
        return toResponses(orderRepository.findAllByOwnerIdOrderByCreatedAtDesc(ownerId(jwt), pageable).getContent());
    }

    /** How many orders are in each status, every status included, so the dashboard isn't limited to one page. */
    @GetMapping("/counts")
    public Map<OrderStatus, Long> countOrders(@AuthenticationPrincipal Jwt jwt) {
        Map<OrderStatus, Long> counts = new EnumMap<>(OrderStatus.class);
        for (OrderStatus status : OrderStatus.values()) {
            counts.put(status, 0L);
        }
        orderRepository.countByStatus(ownerId(jwt)).forEach(c -> counts.put(c.getStatus(), c.getCount()));
        return counts;
    }

    @GetMapping("/{id}")
    public OrderResponse getOrder(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return toResponses(List.of(orderService.getOrder(id, ownerId(jwt)))).get(0);
    }

    /** Ships a confirmed order: its reserved units leave on-hand stock. */
    @PostMapping("/{id}/fulfill")
    public OrderResponse fulfill(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return toResponses(List.of(orderService.fulfill(id, ownerId(jwt)))).get(0);
    }

    /** Cancels a confirmed order and releases its reservation. */
    @PostMapping("/{id}/cancel")
    public OrderResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return toResponses(List.of(orderService.cancel(id, ownerId(jwt)))).get(0);
    }

    private Long ownerId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }

    // Loads the items for every order in one query.
    private List<OrderResponse> toResponses(List<Order> orders) {
        Map<Long, List<OrderItemResponse>> itemsByOrder = orderItemRepository
                .findByOrderIdIn(orders.stream().map(Order::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(
                        item -> item.getOrder().getId(),
                        Collectors.mapping(
                                item -> new OrderItemResponse(item.getId(),
                                        item.getProduct() == null ? null : item.getProduct().getId(), item.getQuantity()),
                                Collectors.toList())));

        return orders.stream()
                .map(order -> new OrderResponse(
                        order.getId(),
                        order.getChannel(),
                        order.getExternalOrderId(),
                        order.getStatus().name(),
                        order.getCreatedAt(),
                        order.getUpdatedAt(),
                        itemsByOrder.getOrDefault(order.getId(), List.of())))
                .toList();
    }
}
