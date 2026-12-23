package io.github.om781.ordersaga.order.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.order.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The order mapping against a real PostgreSQL: lines survive a round trip in order, ownership is part of the query,
 * and {@code @Version} catches a lost update. Each step commits for real, like separate requests would.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class OrderRepositoryIT {

    @Autowired
    OrderRepository orders;

    @Autowired
    PlatformTransactionManager transactionManager;

    TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
    }

    @Test
    void anOrderAndItsLinesSurviveARoundTrip() {
        UUID id = newOrder("customer-1");

        Order loaded = tx.execute(status -> orders.findWithLinesByIdAndCustomerId(id, "customer-1").orElseThrow());

        assertThat(id.version()).as("UUID version").isEqualTo(7);
        assertThat(loaded.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(loaded.getTotal()).isEqualByComparingTo("207.50");
        // Read after the transaction closed: the entity graph loaded the lines up front.
        assertThat(loaded.getLines()).extracting(OrderLine::getSku).containsExactly("KEYBOARD-MX", "MOUSE-WL");
    }

    @Test
    void anotherCustomerCannotLoadTheOrder() {
        UUID id = newOrder("customer-1");

        assertThat(orders.findWithLinesByIdAndCustomerId(id, "customer-2")).isEmpty();
    }

    @Test
    void theVersionStopsALostUpdate() {
        UUID id = newOrder("customer-1");
        // Two "requests" read the same PENDING order ...
        Order first = tx.execute(status -> orders.findById(id).orElseThrow());
        Order second = tx.execute(status -> orders.findById(id).orElseThrow());

        // ... the first one saves its change ...
        first.confirm();
        tx.executeWithoutResult(status -> orders.save(first));

        // ... and the second one's change, based on a now-stale read, is refused instead of overwriting it.
        second.reject("Not enough stock");
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> orders.save(second)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        OrderStatus stored = tx.execute(status -> orders.findById(id).orElseThrow().getStatus());
        assertThat(stored).isEqualTo(OrderStatus.CONFIRMED);
    }

    private UUID newOrder(String customerId) {
        Order order = Order.place(customerId, List.of(
                new OrderLine("KEYBOARD-MX", "Mechanical keyboard", new BigDecimal("89.00"), 2),
                new OrderLine("MOUSE-WL", "Wireless mouse", new BigDecimal("29.50"), 1)));
        return tx.execute(status -> orders.save(order).getId());
    }
}
