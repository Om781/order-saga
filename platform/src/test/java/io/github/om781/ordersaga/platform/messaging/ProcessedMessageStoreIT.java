package io.github.om781.ordersaga.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The dedupe store against a real PostgreSQL, including two deliveries of one message racing each other. */
@SpringBootTest(classes = MessagingTestApplication.class, properties = "messaging.scheduling-enabled=false")
class ProcessedMessageStoreIT {

    @Autowired
    ProcessedMessageStore processed;

    @Autowired
    OutboxPurger purger;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
    }

    @Test
    void aMessageIsNewOnlyTheFirstTime() {
        UUID messageId = UUID.randomUUID();

        assertThat(mark(messageId)).isTrue();
        assertThat(mark(messageId)).isFalse();
    }

    @Test
    void aMarkThatRollsBackIsForgotten() {
        UUID messageId = UUID.randomUUID();

        // Processing failed after the mark, so the whole transaction rolled back ...
        tx.executeWithoutResult(status -> {
            processed.markProcessed(messageId);
            status.setRollbackOnly();
        });

        // ... and the redelivered message is processed again.
        assertThat(mark(messageId)).isTrue();
    }

    @Test
    void whenOneMessageIsDeliveredTwiceAtOnceExactlyOneDeliveryWins() throws Exception {
        UUID messageId = UUID.randomUUID();
        int deliveries = 10;
        CountDownLatch startTogether = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();

        try (ExecutorService consumers = Executors.newFixedThreadPool(deliveries)) {
            for (int i = 0; i < deliveries; i++) {
                results.add(consumers.submit(() -> {
                    startTogether.await();
                    return mark(messageId);
                }));
            }
            startTogether.countDown();

            int winners = 0;
            for (Future<Boolean> result : results) {
                winners += result.get() ? 1 : 0;
            }
            assertThat(winners).isEqualTo(1);
        }
    }

    @Test
    void refusesToMarkOutsideATransaction() {
        assertThatIllegalStateException().isThrownBy(() -> processed.markProcessed(UUID.randomUUID()));
    }

    @Test
    void thePurgeForgetsOnlyOldMessageIds() {
        UUID old = UUID.randomUUID();
        UUID recent = UUID.randomUUID();
        mark(old);
        mark(recent);
        jdbc.sql("update processed_messages set processed_at = now() - interval '15 days' where message_id = :id").param("id", old).update();

        purger.purge();

        assertThat(mark(old)).as("forgotten, so it counts as new again").isTrue();
        assertThat(mark(recent)).as("still remembered").isFalse();
    }

    private boolean mark(UUID messageId) {
        return Boolean.TRUE.equals(tx.execute(status -> processed.markProcessed(messageId)));
    }
}
