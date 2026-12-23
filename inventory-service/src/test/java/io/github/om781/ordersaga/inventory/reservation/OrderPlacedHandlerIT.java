package io.github.om781.ordersaga.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.github.om781.ordersaga.inventory.TestcontainersConfiguration;
import io.github.om781.ordersaga.inventory.catalog.Product;
import io.github.om781.ordersaga.inventory.catalog.ProductRepository;
import io.github.om781.ordersaga.inventory.reservation.InventoryEvents.StockRejected;
import io.github.om781.ordersaga.inventory.reservation.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.inventory.reservation.OrderEvents.OrderPlaced;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Reserving stock for placed orders against a real PostgreSQL: all or nothing, once per message, and safe when many
 * orders compete for the same products. The handler is called directly; OrderEventsListenerIT covers the Kafka side.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OrderPlacedHandlerIT {

    @Autowired
    OrderPlacedHandler handler;

    @Autowired
    ProductRepository products;

    @Autowired
    JdbcClient jdbc;

    @Test
    void reservesEveryLineAndAnswersStockReserved() {
        String keyboard = newProduct(5);
        String mouse = newProduct(5);
        UUID orderId = UUID.randomUUID();

        handler.handle(UUID.randomUUID(), order(orderId, line(keyboard, 2), line(mouse, 1)));

        assertThat(available(keyboard)).isEqualTo(3);
        assertThat(available(mouse)).isEqualTo(4);
        assertThat(answers(orderId)).containsExactly(StockReserved.TYPE);
    }

    @Test
    void takesNothingWhenAnyLineIsShortAndSaysWhich() {
        String plenty = newProduct(5);
        String scarce = newProduct(1);
        UUID orderId = UUID.randomUUID();

        handler.handle(UUID.randomUUID(), order(orderId, line(plenty, 2), line(scarce, 3)));

        assertThat(available(plenty)).as("given back").isEqualTo(5);
        assertThat(available(scarce)).isEqualTo(1);
        assertThat(answers(orderId)).containsExactly(StockRejected.TYPE);
        assertThat(jdbc.sql("select payload ->> 'reason' from outbox_events where message_key = :key")
                .param("key", orderId.toString()).query(String.class).single())
                .isEqualTo("Not enough stock for " + scarce);
    }

    @Test
    void anUnknownProductRejectsTheOrder() {
        String known = newProduct(5);
        UUID orderId = UUID.randomUUID();

        handler.handle(UUID.randomUUID(), order(orderId, line(known, 1), line("NO-SUCH-SKU", 1)));

        assertThat(available(known)).isEqualTo(5);
        assertThat(answers(orderId)).containsExactly(StockRejected.TYPE);
    }

    @Test
    void aRedeliveredOrderTakesItsStockOnlyOnce() {
        String sku = newProduct(5);
        UUID orderId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();
        OrderPlaced order = order(orderId, line(sku, 2));

        handler.handle(messageId, order);
        handler.handle(messageId, order);

        assertThat(available(sku)).isEqualTo(3);
        assertThat(answers(orderId)).hasSize(1);
    }

    @Test
    void competingOrdersNeitherOversellNorDeadlock() throws Exception {
        String first = newProduct(10);
        String second = newProduct(10);
        int orders = 20;
        CountDownLatch startTogether = new CountDownLatch(1);
        List<UUID> orderIds = new ArrayList<>();
        List<Future<?>> results = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(orders)) {
            for (int i = 0; i < orders; i++) {
                UUID orderId = UUID.randomUUID();
                orderIds.add(orderId);
                // Half the orders list the products one way round, half the other. Locking rows in the order given
                // would let two of them each wait for the other's row: a deadlock, which PostgreSQL breaks by failing one.
                OrderPlaced order = i % 2 == 0
                        ? order(orderId, line(first, 1), line(second, 1))
                        : order(orderId, line(second, 1), line(first, 1));
                results.add(pool.submit(() -> {
                    startTogether.await();
                    handler.handle(UUID.randomUUID(), order);
                    return null;
                }));
            }
            startTogether.countDown();
            for (Future<?> result : results) {
                result.get(); // throws if any order failed, for example on a deadlock
            }
        }

        assertThat(available(first)).isZero();
        assertThat(available(second)).isZero();
        List<String> answers = orderIds.stream().flatMap(orderId -> answers(orderId).stream()).toList();
        assertThat(answers).filteredOn(StockReserved.TYPE::equals).hasSize(10);
        assertThat(answers).filteredOn(StockRejected.TYPE::equals).hasSize(10);
    }

    private String newProduct(int stock) {
        String sku = "TEST-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        products.save(Product.create(sku, "Test product", new BigDecimal("10.00"), stock));
        return sku;
    }

    private int available(String sku) {
        return products.findById(sku).orElseThrow().getAvailable();
    }

    /** The event types inventory wrote to its outbox for this order, oldest first. */
    private List<String> answers(UUID orderId) {
        return jdbc.sql("select event_type from outbox_events where message_key = :key order by id")
                .param("key", orderId.toString())
                .query(String.class)
                .list();
    }

    private static OrderPlaced order(UUID orderId, OrderPlaced.Line... lines) {
        return new OrderPlaced(orderId, Arrays.asList(lines), Instant.now());
    }

    private static OrderPlaced.Line line(String sku, int quantity) {
        return new OrderPlaced.Line(sku, quantity);
    }
}
