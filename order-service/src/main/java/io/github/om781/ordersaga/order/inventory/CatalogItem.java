package io.github.om781.ordersaga.order.inventory;

import java.math.BigDecimal;

/**
 * One product as inventory-service's {@code /internal/products} returns it. order-service keeps its own copy of this
 * shape instead of sharing a class with inventory-service, so either side can change internally without the other.
 */
public record CatalogItem(String sku, String name, BigDecimal price, boolean active) {
}
