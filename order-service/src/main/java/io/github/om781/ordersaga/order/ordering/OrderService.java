package io.github.om781.ordersaga.order.ordering;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.github.om781.ordersaga.order.inventory.CatalogItem;
import io.github.om781.ordersaga.order.inventory.InventoryClient;
import io.github.om781.ordersaga.order.ordering.OrderEvents.OrderPlaced;
import io.github.om781.ordersaga.platform.messaging.OutboxWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

@Service
public class OrderService {

    /** What the customer asked for. Prices are deliberately absent: the client never gets to set them. */
    public record RequestedLine(String sku, int quantity) {
    }

    private final OrderRepository orders;
    private final InventoryClient inventory;
    private final OutboxWriter outbox;
    private final TransactionOperations tx;

    public OrderService(OrderRepository orders, InventoryClient inventory, OutboxWriter outbox, TransactionOperations tx) {
        this.orders = orders;
        this.inventory = inventory;
        this.outbox = outbox;
        this.tx = tx;
    }

    /**
     * Prices the order with inventory's current catalogue and stores it as PENDING, together with an
     * {@link OrderPlaced} event that starts the saga: inventory reserves the stock and answers, and the order becomes
     * CONFIRMED or REJECTED.
     *
     * <p>Not {@code @Transactional} as a whole, on purpose: the HTTP call to inventory happens before any database
     * transaction starts, so a slow inventory never holds a database connection. Only the two inserts at the end share
     * a short transaction. Kafka isn't involved at all, so orders are accepted even while Kafka is down.
     */
    public Order place(String customerId, List<RequestedLine> requested) {
        Map<String, Integer> quantities = new LinkedHashMap<>();
        for (RequestedLine line : requested) {
            if (quantities.putIfAbsent(line.sku(), line.quantity()) != null) {
                throw new InvalidOrderException("SKU " + line.sku() + " is on more than one line; put its total quantity on one line");
            }
        }

        Map<String, CatalogItem> catalog = inventory.findProducts(quantities.keySet()).stream()
                .collect(Collectors.toMap(CatalogItem::sku, Function.identity()));

        List<String> unavailable = quantities.keySet().stream()
                .filter(sku -> !catalog.containsKey(sku) || !catalog.get(sku).active())
                .toList();
        if (!unavailable.isEmpty()) {
            throw new UnknownProductException(unavailable);
        }

        List<OrderLine> lines = quantities.entrySet().stream()
                .map(entry -> {
                    CatalogItem item = catalog.get(entry.getKey());
                    return new OrderLine(item.sku(), item.name(), item.price(), entry.getValue());
                })
                .toList();
        Order order = Order.place(customerId, lines);

        // The order and its event commit together: there's never an order without its event, or an event without its order.
        return tx.execute(status -> {
            Order saved = orders.save(order);
            outbox.append(OrderEvents.TOPIC, saved.getId().toString(), OrderPlaced.TYPE, OrderPlaced.of(saved));
            return saved;
        });
    }

    @Transactional(readOnly = true)
    public List<Order> ordersOf(String customerId) {
        return orders.findTop50ByCustomerIdOrderByCreatedAtDesc(customerId);
    }

    @Transactional(readOnly = true)
    public Order orderOf(String customerId, UUID id) {
        return orders.findWithLinesByIdAndCustomerId(id, customerId).orElseThrow(() -> new OrderNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<Order> recentOrders() {
        return orders.findTop50ByOrderByCreatedAtDesc();
    }

    @Transactional(readOnly = true)
    public Order order(UUID id) {
        return orders.findWithLinesById(id).orElseThrow(() -> new OrderNotFoundException(id));
    }
}
