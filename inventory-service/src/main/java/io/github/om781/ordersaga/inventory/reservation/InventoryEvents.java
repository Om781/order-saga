package io.github.om781.ordersaga.inventory.reservation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The events inventory-service publishes, on {@value #TOPIC}: its answer to each placed order. Their JSON is a
 * contract with order-service, pinned by {@code contracts/inventory.events.v1}.
 */
public final class InventoryEvents {

    public static final String TOPIC = "inventory.events.v1";

    private InventoryEvents() {
    }

    /** All of the order's stock is set aside. */
    public record StockReserved(UUID orderId, Instant reservedAt) {

        public static final String TYPE = "StockReserved";
    }

    /**
     * Some products weren't available in the quantity ordered (or are no longer sold), so none of the order's stock
     * was taken.
     *
     * @param skus the products that were short
     */
    public record StockRejected(UUID orderId, String reason, List<String> skus, Instant rejectedAt) {

        public static final String TYPE = "StockRejected";
    }
}
