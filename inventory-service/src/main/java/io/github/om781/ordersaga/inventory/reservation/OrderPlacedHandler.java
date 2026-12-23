package io.github.om781.ordersaga.inventory.reservation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

import io.github.om781.ordersaga.inventory.catalog.ProductRepository;
import io.github.om781.ordersaga.inventory.reservation.InventoryEvents.StockRejected;
import io.github.om781.ordersaga.inventory.reservation.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.inventory.reservation.OrderEvents.OrderPlaced;
import io.github.om781.ordersaga.platform.messaging.OutboxWriter;
import io.github.om781.ordersaga.platform.messaging.ProcessedMessageStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The middle step of the saga: reserve the stock for a placed order, all or nothing, and answer with
 * {@link StockReserved} or {@link StockRejected}.
 *
 * <p>One transaction covers the dedupe mark, the stock changes and the answer in the outbox, so a redelivered
 * {@code OrderPlaced} can never take the stock twice, and an answer is published if and only if the stock change
 * committed.
 */
@Component
public class OrderPlacedHandler {

    private static final Logger log = LoggerFactory.getLogger(OrderPlacedHandler.class);

    private final ProductRepository products;
    private final ProcessedMessageStore processed;
    private final OutboxWriter outbox;

    public OrderPlacedHandler(ProductRepository products, ProcessedMessageStore processed, OutboxWriter outbox) {
        this.products = products;
        this.processed = processed;
        this.outbox = outbox;
    }

    @Transactional
    public void handle(UUID messageId, OrderPlaced order) {
        if (!processed.markProcessed(messageId)) {
            log.debug("Skipping message {}: order {} was already handled", messageId, order.orderId());
            return;
        }

        // Rows are locked in SKU order. Two orders for the same products then queue up instead of each holding a row
        // the other one needs, which would be a deadlock.
        SortedMap<String, Integer> wanted = new TreeMap<>();
        order.lines().forEach(line -> wanted.merge(line.sku(), line.quantity(), Integer::sum));

        Map<String, Integer> reserved = new LinkedHashMap<>();
        List<String> unavailable = new ArrayList<>();
        wanted.forEach((sku, quantity) -> {
            // The same conditional UPDATE as in milestone 1: it can't oversell, however many orders run at once.
            if (products.reserve(sku, quantity) == 1) {
                reserved.put(sku, quantity);
            } else {
                unavailable.add(sku);
            }
        });

        String key = order.orderId().toString();
        if (unavailable.isEmpty()) {
            outbox.append(InventoryEvents.TOPIC, key, StockReserved.TYPE, new StockReserved(order.orderId(), Instant.now()));
            log.info("Reserved stock for order {}", order.orderId());
            return;
        }

        // All or nothing: give back what this order took. Nobody else has seen those units, because this transaction
        // hasn't committed, and it still holds the row locks.
        reserved.forEach(products::adjustStock);
        String reason = "Not enough stock for " + String.join(", ", unavailable);
        outbox.append(InventoryEvents.TOPIC, key, StockRejected.TYPE, new StockRejected(order.orderId(), reason, unavailable, Instant.now()));
        log.info("Rejected order {}: {}", order.orderId(), reason);
    }
}
