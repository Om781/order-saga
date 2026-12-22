package io.github.om781.ordersaga.inventory.catalog;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, String> {

    List<Product> findAllByActiveTrueOrderBySku();

    List<Product> findAllBySkuInOrderBySku(Collection<String> skus);

    /**
     * Takes {@code quantity} units if, and only if, that many are available. The check and the decrement are one
     * atomic statement, so two concurrent reservations can't both see the same stock: the database row lock
     * serialises them and the second one re-evaluates {@code available >= :quantity}.
     *
     * @return 1 if the stock was reserved, 0 if the product is unknown, inactive or short of stock
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Product p
               set p.available = p.available - :quantity, p.updatedAt = current_timestamp
             where p.sku = :sku and p.active = true and p.available >= :quantity
            """)
    int reserve(@Param("sku") String sku, @Param("quantity") int quantity);

    /**
     * Adds {@code delta} units (negative to remove), unless that would take stock below zero.
     *
     * @return 1 if applied, 0 if the product is unknown or the result would be negative
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Product p
               set p.available = p.available + :delta, p.updatedAt = current_timestamp
             where p.sku = :sku and p.available + :delta >= 0
            """)
    int adjustStock(@Param("sku") String sku, @Param("delta") int delta);
}
