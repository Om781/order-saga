package io.github.om781.ordersaga.inventory.catalog;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.annotations.DynamicUpdate;
import org.springframework.data.domain.Persistable;

/**
 * A sellable product and its available stock.
 *
 * <p>The SKU is the primary key and is assigned by the admin, not generated. Implementing {@link Persistable} makes
 * {@code save()} INSERT a new product instead of merging it. A duplicate SKU then fails on the primary key, rather
 * than silently overwriting the existing product.
 *
 * <p>Stock is never changed here by read-modify-write. {@link ProductRepository} changes it with conditional UPDATEs
 * so concurrent orders can't oversell.
 *
 * <p>{@link DynamicUpdate}: saving an edit writes only the columns it changed. Hibernate's default UPDATE writes every
 * column, so an edit would write back the stock it loaded, undoing any reservation committed since.
 */
@Entity
@Table(name = "products")
@DynamicUpdate
public class Product implements Persistable<String> {

    @Id
    private String sku;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private BigDecimal price;

    @Column(nullable = false)
    private int available;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Transient
    private boolean isNew;

    protected Product() {
    }

    public static Product create(String sku, String name, BigDecimal price, int initialStock) {
        Product product = new Product();
        product.sku = sku;
        product.name = name;
        product.price = price;
        product.available = initialStock;
        product.active = true;
        product.updatedAt = Instant.now();
        product.isNew = true;
        return product;
    }

    public void update(String name, BigDecimal price, boolean active) {
        this.name = name;
        this.price = price;
        this.active = active;
        this.updatedAt = Instant.now();
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    @Override
    public String getId() {
        return sku;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public String getSku() {
        return sku;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public int getAvailable() {
        return available;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
