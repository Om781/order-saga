package io.github.om781.ordersaga.order.ordering;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.github.om781.ordersaga.order.inventory.CatalogItem;
import io.github.om781.ordersaga.order.inventory.InventoryClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {

    /** What the customer asked for. Prices are deliberately absent: the client never gets to set them. */
    public record RequestedLine(String sku, int quantity) {
    }

    private final OrderRepository orders;
    private final InventoryClient inventory;

    public OrderService(OrderRepository orders, InventoryClient inventory) {
        this.orders = orders;
        this.inventory = inventory;
    }

    /**
     * Prices the order with inventory's current catalogue and stores it as PENDING.
     *
     * <p>Not {@code @Transactional}, on purpose: the HTTP call to inventory happens before any database transaction
     * starts, so a slow inventory never holds a database connection. The single {@code save} runs in its own short
     * transaction.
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
        return orders.save(Order.place(customerId, lines));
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
