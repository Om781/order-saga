package io.github.om781.ordersaga.order.ordering;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderRepository extends JpaRepository<Order, UUID> {

    /** Lists load only the order rows; lines are fetched when a single order is opened. */
    List<Order> findTop50ByCustomerIdOrderByCreatedAtDesc(String customerId);

    List<Order> findTop50ByOrderByCreatedAtDesc();

    /**
     * The order with its lines in one query, but only if it belongs to this customer. Anyone else's order looks
     * exactly like one that doesn't exist.
     */
    @EntityGraph(attributePaths = "lines")
    Optional<Order> findWithLinesByIdAndCustomerId(UUID id, String customerId);

    @EntityGraph(attributePaths = "lines")
    Optional<Order> findWithLinesById(UUID id);
}
