package io.github.om781.ordersaga.order.ordering;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.UuidGenerator;

/**
 * A customer's order: the aggregate root, so its lines are only ever changed through it.
 *
 * <p>Status changes are guarded twice. In memory, only a PENDING order can be confirmed or rejected. In the database,
 * {@link Version} makes every UPDATE check the version it read, so if two updates race (say, a stock reply and a
 * cancellation), the second fails instead of silently overwriting the first.
 *
 * <p>The version is a {@code Long}, not a {@code long}: Spring Data treats an entity whose version is still null as
 * new, so {@code save()} INSERTs it without first checking whether the row exists.
 */
@Entity
@Table(name = "orders")
public class Order {

    private static final int MAX_REASON_LENGTH = 200;

    /** Time-ordered (UUIDv7), so new rows land at the end of the primary-key index instead of at random places. */
    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** The customer's Keycloak user id: the {@code sub} claim of their access token. */
    @Column(name = "customer_id", nullable = false, updatable = false)
    private String customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private OrderStatus status;

    @ElementCollection
    @CollectionTable(name = "order_lines", joinColumns = @JoinColumn(name = "order_id"))
    @OrderColumn(name = "line_no")
    private List<OrderLine> lines = new ArrayList<>();

    @Column(nullable = false)
    private BigDecimal total;

    @Column(name = "rejection_reason")
    private String rejectionReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private Long version;

    protected Order() {
    }

    /** A new PENDING order. The total is computed here, from the lines' server-side prices. */
    public static Order place(String customerId, List<OrderLine> lines) {
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("An order needs at least one line");
        }
        Order order = new Order();
        order.customerId = customerId;
        order.status = OrderStatus.PENDING;
        order.lines.addAll(lines);
        order.total = lines.stream().map(OrderLine::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        order.createdAt = Instant.now();
        order.updatedAt = order.createdAt;
        return order;
    }

    /** Inventory reserved the stock. */
    public void confirm() {
        requirePending();
        status = OrderStatus.CONFIRMED;
        updatedAt = Instant.now();
    }

    /** Inventory couldn't reserve the stock. A long reason is shortened to fit its column. */
    public void reject(String reason) {
        requirePending();
        status = OrderStatus.REJECTED;
        rejectionReason = reason.length() <= MAX_REASON_LENGTH ? reason : reason.substring(0, MAX_REASON_LENGTH - 3) + "...";
        updatedAt = Instant.now();
    }

    private void requirePending() {
        if (status != OrderStatus.PENDING) {
            throw new IllegalStateException("Order " + id + " is already " + status);
        }
    }

    public UUID getId() {
        return id;
    }

    public String getCustomerId() {
        return customerId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public List<OrderLine> getLines() {
        return List.copyOf(lines);
    }

    public BigDecimal getTotal() {
        return total;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** How many times the stored order has been updated; null until it is first saved. */
    public Long getVersion() {
        return version;
    }
}
