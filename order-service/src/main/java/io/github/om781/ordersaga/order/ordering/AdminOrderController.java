package io.github.om781.ordersaga.order.ordering;

import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.order.ordering.OrderDtos.OrderResponse;
import io.github.om781.ordersaga.order.ordering.OrderDtos.OrderSummary;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Every customer's orders, read-only. Admin role only (see SecurityConfig). */
@RestController
@RequestMapping("/api/admin/orders")
public class AdminOrderController {

    private final OrderService orderService;

    public AdminOrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping
    public List<OrderSummary> recent() {
        return orderService.recentOrders().stream().map(OrderSummary::from).toList();
    }

    @GetMapping("/{id}")
    public OrderResponse get(@PathVariable UUID id) {
        return OrderResponse.from(orderService.order(id));
    }
}
