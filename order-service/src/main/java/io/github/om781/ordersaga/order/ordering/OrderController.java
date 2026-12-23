package io.github.om781.ordersaga.order.ordering;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.order.ordering.OrderDtos.OrderResponse;
import io.github.om781.ordersaga.order.ordering.OrderDtos.OrderSummary;
import io.github.om781.ordersaga.order.ordering.OrderDtos.PlaceOrderRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A customer's own orders. Customer role only (see SecurityConfig). The customer is always the token's subject,
 * never an id from the URL or body, so nobody can act as someone else.
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> place(@AuthenticationPrincipal Jwt token, @Valid @RequestBody PlaceOrderRequest request) {
        Order order = orderService.place(token.getSubject(), request.requestedLines());
        return ResponseEntity.created(URI.create("/api/orders/" + order.getId())).body(OrderResponse.from(order));
    }

    @GetMapping
    public List<OrderSummary> list(@AuthenticationPrincipal Jwt token) {
        return orderService.ordersOf(token.getSubject()).stream().map(OrderSummary::from).toList();
    }

    @GetMapping("/{id}")
    public OrderResponse get(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return OrderResponse.from(orderService.orderOf(token.getSubject(), id));
    }
}
