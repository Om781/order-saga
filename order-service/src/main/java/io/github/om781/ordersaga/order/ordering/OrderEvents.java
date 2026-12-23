package io.github.om781.ordersaga.order.ordering;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The events order-service publishes, on {@value #TOPIC}. Their JSON is a contract with inventory-service, pinned by
 * {@code contracts/order.events.v1}.
 */
public final class OrderEvents {

    public static final String TOPIC = "order.events.v1";

    private OrderEvents() {
    }

    /**
     * An order was placed and waits for its stock. Only what inventory needs: no prices, and no customer, so nothing
     * personal ends up on the topic.
     */
    public record OrderPlaced(UUID orderId, List<Line> lines, Instant placedAt) {

        public static final String TYPE = "OrderPlaced";

        public record Line(String sku, int quantity) {
        }

        static OrderPlaced of(Order order) {
            return new OrderPlaced(order.getId(),
                    order.getLines().stream().map(line -> new Line(line.getSku(), line.getQuantity())).toList(),
                    order.getCreatedAt());
        }
    }
}
