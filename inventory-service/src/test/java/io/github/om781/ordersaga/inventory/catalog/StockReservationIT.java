package io.github.om781.ordersaga.inventory.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import io.github.om781.ordersaga.inventory.TestcontainersConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Proves the conditional UPDATEs against a real PostgreSQL, and that nothing else writes over the stock they change.
 * Each test commits for real, instead of using the usual per-test rollback, because the concurrency tests need
 * separate transactions racing each other.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TestcontainersConfiguration.class, ProductService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class StockReservationIT {

    @Autowired
    ProductRepository products;

    @Autowired
    ProductService productService;

    @Autowired
    PlatformTransactionManager transactionManager;

    TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
    }

    @Test
    void reservesWhenEnoughStockIsAvailable() {
        String sku = newProduct(5);

        assertThat(inTx(() -> products.reserve(sku, 3))).isEqualTo(1);
        assertThat(available(sku)).isEqualTo(2);
    }

    @Test
    void refusesWhenStockIsShortAndLeavesItUntouched() {
        String sku = newProduct(2);

        assertThat(inTx(() -> products.reserve(sku, 3))).isZero();
        assertThat(available(sku)).isEqualTo(2);
    }

    @Test
    void refusesInactiveAndUnknownProducts() {
        String sku = newProduct(5);
        tx.executeWithoutResult(s -> products.findById(sku).orElseThrow().update("Retired", BigDecimal.ONE, false));

        assertThat(inTx(() -> products.reserve(sku, 1))).isZero();
        assertThat(inTx(() -> products.reserve("NO-SUCH-SKU", 1))).isZero();
    }

    @Test
    void concurrentReservationsNeverOversell() throws Exception {
        String sku = newProduct(5);
        int buyers = 20;
        CountDownLatch startTogether = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(buyers)) {
            for (int i = 0; i < buyers; i++) {
                results.add(pool.submit(() -> {
                    startTogether.await();
                    return inTx(() -> products.reserve(sku, 1));
                }));
            }
            startTogether.countDown();

            int reserved = 0;
            for (Future<Integer> result : results) {
                reserved += result.get();
            }
            assertThat(reserved).isEqualTo(5);
        }
        assertThat(available(sku)).isZero();
    }

    @Test
    void aProductEditNeverUndoesAReservationMadeMeanwhile() {
        String sku = newProduct(5);
        TransactionTemplate separately = new TransactionTemplate(transactionManager);
        separately.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        tx.executeWithoutResult(edit -> {
            // An admin's edit loads the product, with 5 in stock ...
            productService.update(sku, "Renamed", new BigDecimal("12.00"), true);
            // ... a customer's reservation commits in a transaction of its own ...
            Integer reserved = separately.execute(reservation -> products.reserve(sku, 2));
            assertThat(reserved).isEqualTo(1);
            // ... and the edit is written when its own transaction commits, here.
        });

        Product product = inTx(() -> products.findById(sku).orElseThrow());
        assertThat(product.getName()).isEqualTo("Renamed");
        assertThat(product.getAvailable()).isEqualTo(3);
    }

    @Test
    void stockAdjustmentsNeverGoNegative() {
        String sku = newProduct(2);

        assertThat(inTx(() -> products.adjustStock(sku, -3))).isZero();
        assertThat(available(sku)).isEqualTo(2);

        assertThat(inTx(() -> products.adjustStock(sku, -2))).isEqualTo(1);
        assertThat(inTx(() -> products.adjustStock(sku, 7))).isEqualTo(1);
        assertThat(available(sku)).isEqualTo(7);
    }

    private String newProduct(int stock) {
        String sku = "TEST-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        tx.executeWithoutResult(s -> products.save(Product.create(sku, "Test product", new BigDecimal("10.00"), stock)));
        return sku;
    }

    private int available(String sku) {
        return inTx(() -> products.findById(sku).orElseThrow().getAvailable());
    }

    private <T> T inTx(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }
}
