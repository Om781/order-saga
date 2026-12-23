package io.github.om781.ordersaga.order.ordering;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response bodies for the order endpoints. */
public final class OrderDtos {

    private OrderDtos() {
    }

    /** Only SKUs and quantities. Any price a client sends is ignored, because there is no field for it. */
    public record PlaceOrderRequest(@NotEmpty @Size(max = 20) List<@Valid @NotNull OrderLineRequest> lines) {

        List<OrderService.RequestedLine> requestedLines() {
            return lines.stream().map(line -> new OrderService.RequestedLine(line.sku(), line.quantity())).toList();
        }
    }

    public record OrderLineRequest(
            @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9-]{1,63}", message = "must be upper-case letters, digits and dashes") String sku,
            @Min(1) @Max(100) int quantity) {
    }

    public record OrderResponse(UUID id, String customerId, OrderStatus status, BigDecimal total, List<LineResponse> lines,
            String rejectionReason, Instant createdAt) {

        static OrderResponse from(Order order) {
            return new OrderResponse(order.getId(), order.getCustomerId(), order.getStatus(), order.getTotal(),
                    order.getLines().stream().map(LineResponse::from).toList(), order.getRejectionReason(),
                    order.getCreatedAt());
        }
    }

    public record LineResponse(String sku, String name, BigDecimal unitPrice, int quantity, BigDecimal lineTotal) {

        static LineResponse from(OrderLine line) {
            return new LineResponse(line.getSku(), line.getProductName(), line.getUnitPrice(), line.getQuantity(),
                    line.lineTotal());
        }
    }

    /**
     * One row in an order list. Lines are left out, so listing never has to load them; the rejection reason is kept,
     * so a list can say why an order failed.
     */
    public record OrderSummary(UUID id, String customerId, OrderStatus status, BigDecimal total, String rejectionReason,
            Instant createdAt) {

        static OrderSummary from(Order order) {
            return new OrderSummary(order.getId(), order.getCustomerId(), order.getStatus(), order.getTotal(),
                    order.getRejectionReason(), order.getCreatedAt());
        }
    }
}
