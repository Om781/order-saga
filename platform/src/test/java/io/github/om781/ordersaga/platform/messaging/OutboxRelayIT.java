package io.github.om781.ordersaga.platform.messaging;

import static io.github.om781.ordersaga.platform.messaging.MessagingTestApplication.TOPIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The outbox against real PostgreSQL and Kafka. The background schedule is off, so each test runs the relay itself
 * and knows exactly what it published.
 */
@SpringBootTest(classes = MessagingTestApplication.class, properties = "messaging.scheduling-enabled=false")
class OutboxRelayIT {

    @Autowired
    OutboxWriter outbox;

    @Autowired
    OutboxRelay relay;

    @Autowired
    OutboxPurger purger;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    ProducerFactory<String, String> producerFactory;

    @Autowired
    ConsumerFactory<String, String> consumerFactory;

    TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        jdbc.sql("delete from outbox_events").update();
    }

    @Test
    void publishesAnEventWithItsKeyHeadersAndPayload() {
        String key = newKey();
        UUID messageId = inTx(() -> outbox.append(TOPIC, key, "ThingHappened", Map.of("thing", "first")));

        assertThat(relay.publishPending()).isEqualTo(1);

        assertThat(publishedWith(key)).singleElement().satisfies(record -> {
            assertThat(header(record, EventHeaders.MESSAGE_ID)).isEqualTo(messageId.toString());
            assertThat(header(record, EventHeaders.EVENT_TYPE)).isEqualTo("ThingHappened");
            assertThat(record.value()).isEqualTo("{\"thing\":\"first\"}");
        });
        assertThat(row(messageId).publishedAt()).isNotNull();
    }

    @Test
    void aPublishedEventIsNotSentAgain() {
        String key = newKey();
        inTx(() -> outbox.append(TOPIC, key, "ThingHappened", Map.of("thing", "once")));

        assertThat(relay.publishPending()).isEqualTo(1);
        assertThat(relay.publishPending()).isZero();
        assertThat(publishedWith(key)).hasSize(1);
    }

    @Test
    void eventsWaitWhileKafkaIsUnreachableAndGoOutOnceItIsBack() {
        UUID messageId = inTx(() -> outbox.append(TOPIC, newKey(), "ThingHappened", Map.of("thing", "patient")));
        KafkaTemplate<String, String> unreachable = new KafkaTemplate<>(producerFactory, Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:1",
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 500));

        try {
            assertThat(relayUsing(unreachable).publishPending()).isZero();
        } finally {
            unreachable.destroy();
        }
        OutboxRow waiting = row(messageId);
        assertThat(waiting.publishedAt()).isNull();
        assertThat(waiting.attempts()).isEqualTo(1);
        assertThat(waiting.lastError()).contains("TimeoutException");

        assertThat(relay.publishPending()).isEqualTo(1);
    }

    @Test
    void aFailedEventHoldsBackTheLaterEventsWithItsKeyButNoOthers() {
        String first = newKey();
        String second = newKey();
        UUID tooLarge = inTx(() -> outbox.append(TOPIC, first, "ThingHappened", Map.of("thing", "x".repeat(2_000))));
        UUID otherKey = inTx(() -> outbox.append(TOPIC, second, "ThingHappened", Map.of("thing", "small")));
        UUID sameKeyLater = inTx(() -> outbox.append(TOPIC, first, "ThingHappened", Map.of("thing", "small")));
        // This producer refuses records over 1,000 bytes, so only the first event fails.
        KafkaTemplate<String, String> strict = new KafkaTemplate<>(producerFactory, Map.of(ProducerConfig.MAX_REQUEST_SIZE_CONFIG, 1_000));

        try {
            assertThat(relayUsing(strict).publishPending()).isEqualTo(1);
        } finally {
            strict.destroy();
        }

        assertThat(row(otherKey).publishedAt()).isNotNull();
        assertThat(row(tooLarge).attempts()).isEqualTo(1);
        assertThat(row(tooLarge).lastError()).contains("RecordTooLargeException");
        // Never even tried: sending it now would put it on Kafka ahead of the older event for the same key.
        assertThat(row(sameKeyLater).publishedAt()).isNull();
        assertThat(row(sameKeyLater).attempts()).isZero();
        assertThat(publishedWith(first)).isEmpty();
    }

    @Test
    void onlyOneInstanceRelaysAtATime() throws Exception {
        inTx(() -> outbox.append(TOPIC, newKey(), "ThingHappened", Map.of("thing", "contended")));
        CountDownLatch otherInstanceHasTheLock = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        try (ExecutorService otherInstance = Executors.newSingleThreadExecutor()) {
            Future<Boolean> lockTaken = otherInstance.submit(() -> tx.execute(status -> {
                Boolean locked = jdbc.sql("select pg_try_advisory_xact_lock(:lock)").param("lock", OutboxRelay.RELAY_LOCK)
                        .query(Boolean.class).single();
                otherInstanceHasTheLock.countDown();
                awaitQuietly(release);
                return locked;
            }));
            otherInstanceHasTheLock.await();

            assertThat(relay.publishPending()).isZero();

            release.countDown();
            assertThat(lockTaken.get()).isTrue();
        }
        assertThat(relay.publishPending()).isEqualTo(1);
    }

    @Test
    void refusesToWriteAnEventOutsideATransaction() {
        assertThatIllegalStateException().isThrownBy(() -> outbox.append(TOPIC, newKey(), "ThingHappened", Map.of()));
    }

    @Test
    void thePurgeDeletesOldPublishedEventsButNeverUnpublishedOnes() {
        UUID oldPublished = inTx(() -> outbox.append(TOPIC, newKey(), "ThingHappened", Map.of()));
        UUID recentPublished = inTx(() -> outbox.append(TOPIC, newKey(), "ThingHappened", Map.of()));
        UUID oldUnpublished = inTx(() -> outbox.append(TOPIC, newKey(), "ThingHappened", Map.of()));
        jdbc.sql("update outbox_events set published_at = now() - interval '8 days' where message_id = :id").param("id", oldPublished).update();
        jdbc.sql("update outbox_events set published_at = now() where message_id = :id").param("id", recentPublished).update();
        jdbc.sql("update outbox_events set created_at = now() - interval '30 days' where message_id = :id").param("id", oldUnpublished).update();

        purger.purge();

        assertThat(jdbc.sql("select message_id from outbox_events").query(UUID.class).list())
                .containsExactlyInAnyOrder(recentPublished, oldUnpublished);
    }

    private OutboxRelay relayUsing(KafkaTemplate<String, String> kafka) {
        return new OutboxRelay(jdbc, kafka, transactionManager, 100);
    }

    /** Everything on the topic with this key, read from the start of every partition up to the current end. */
    private List<ConsumerRecord<String, String>> publishedWith(String key) {
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        try (Consumer<String, String> consumer = consumerFactory.createConsumer()) {
            List<TopicPartition> partitions = consumer.partitionsFor(TOPIC).stream()
                    .map(partition -> new TopicPartition(TOPIC, partition.partition()))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);
            while (partitions.stream().anyMatch(partition -> consumer.position(partition) < end.get(partition))) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
        }
        return records.stream().filter(record -> key.equals(record.key())).toList();
    }

    private OutboxRow row(UUID messageId) {
        return jdbc.sql("select published_at, attempts, last_error from outbox_events where message_id = :id")
                .param("id", messageId)
                .query(OutboxRow.class)
                .single();
    }

    private <T> T inTx(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }

    private static String header(ConsumerRecord<?, ?> record, String name) {
        return new String(record.headers().lastHeader(name).value(), StandardCharsets.UTF_8);
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    record OutboxRow(OffsetDateTime publishedAt, int attempts, String lastError) {
    }
}
