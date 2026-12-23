package io.github.om781.ordersaga.inventory.reservation;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * What inventory-service reads from order-service's topic, {@value #TOPIC}. This is inventory-service's own copy of
 * the contract in {@code contracts/order.events.v1}; no classes are shared with order-service.
 *
 * <p>Fields that order-service adds later are ignored. An event that breaks the rules below fails in its constructor,
 * which makes the message unprocessable.
 */
public final class OrderEvents {

    public static final String TOPIC = "order.events.v1";

    private OrderEvents() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OrderPlaced(UUID orderId, List<Line> lines, Instant placedAt) {

        public static final String TYPE = "OrderPlaced";

        public OrderPlaced {
            requireNonNull(orderId, "orderId");
            if (lines == null || lines.isEmpty()) {
                throw new IllegalArgumentException("An order has at least one line");
            }
            lines = List.copyOf(lines);
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Line(String sku, int quantity) {

            public Line {
                requireNonNull(sku, "sku");
                if (quantity < 1) {
                    throw new IllegalArgumentException("Quantity must be at least 1, was " + quantity);
                }
            }
        }
    }
}
