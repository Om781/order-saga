package io.github.om781.ordersaga.order.saga;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * What order-service reads from inventory-service's topic, {@value #TOPIC}. This is order-service's own copy of the
 * contract in {@code contracts/inventory.events.v1}; no classes are shared with inventory-service.
 *
 * <p>Fields that inventory adds later are ignored, so it can extend its events without breaking this service. Missing
 * required fields fail in the constructors, which makes the message unprocessable.
 */
public final class InventoryEvents {

    public static final String TOPIC = "inventory.events.v1";

    private InventoryEvents() {
    }

    /** All of the order's stock is set aside. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StockReserved(UUID orderId, Instant reservedAt) {

        public static final String TYPE = "StockReserved";

        public StockReserved {
            requireNonNull(orderId, "orderId");
        }
    }

    /** Some of the order's products weren't available in the quantity ordered, so none of its stock was taken. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StockRejected(UUID orderId, String reason, List<String> skus, Instant rejectedAt) {

        public static final String TYPE = "StockRejected";

        public StockRejected {
            requireNonNull(orderId, "orderId");
            requireNonNull(reason, "reason");
            skus = skus == null ? List.of() : List.copyOf(skus);
        }
    }
}
