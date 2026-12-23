package io.github.om781.ordersaga.platform.messaging;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes outbox events to Kafka, oldest first, and marks each one published once Kafka has acknowledged it.
 *
 * <p><b>At least once.</b> If the service stops after Kafka's acknowledgement but before the commit, those events are
 * sent again on the next run, with the same message id, and consumers drop the duplicates. An event is never lost: it
 * stays in the table until Kafka has it.
 *
 * <p><b>Ordering.</b> Events with the same key (one order's events) must reach Kafka in the order they were written.
 * <ul>
 *   <li>Within a batch, each round sends the oldest waiting event of every key. Different orders' events go out
 *       together; one order's events go strictly one after the other.</li>
 *   <li>If an event fails, the later events with its key wait for the next run, so they can't overtake it.</li>
 *   <li>Only one instance relays at a time, held by a PostgreSQL advisory lock. Two relays working in parallel could
 *       each take one event of the same order and publish them out of order.</li>
 * </ul>
 *
 * <p><b>Kafka down.</b> The producer gives up within seconds (see {@code max.block.ms} and {@code delivery.timeout.ms}
 * in application.yml). The batch stops, the attempt is counted, and the events wait for the next run. Meanwhile the
 * services keep accepting work, because nothing on the request path talks to Kafka.
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    /** Any fixed number will do; every instance of the service must use the same one. */
    static final long RELAY_LOCK = 0x6f7574626f78L; // "outbox" in ASCII

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;
    private final int batchSize;

    public OutboxRelay(JdbcClient jdbc, KafkaTemplate<String, String> kafka, PlatformTransactionManager transactionManager, int batchSize) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.tx = new TransactionTemplate(transactionManager);
        this.batchSize = batchSize;
    }

    /**
     * Publishes everything that is waiting, one batch per transaction.
     *
     * @return how many events were published
     */
    public int publishPending() {
        int total = 0;
        int published;
        do {
            published = tx.execute(status -> publishBatch());
            total += published;
        } while (published == batchSize);
        return total;
    }

    private int publishBatch() {
        // Released automatically when the transaction ends. Another instance that finds it taken skips this run.
        Boolean locked = jdbc.sql("select pg_try_advisory_xact_lock(:lock)").param("lock", RELAY_LOCK).query(Boolean.class).single();
        if (!Boolean.TRUE.equals(locked)) {
            return 0;
        }

        Map<String, Deque<OutboxRecord>> waiting = new LinkedHashMap<>();
        for (OutboxRecord row : nextBatch()) {
            waiting.computeIfAbsent(row.messageKey(), key -> new ArrayDeque<>()).add(row);
        }

        List<Long> published = new ArrayList<>();
        int failed = 0;
        boolean kafkaUnavailable = false;
        while (!waiting.isEmpty() && !kafkaUnavailable) {
            Map<OutboxRecord, CompletableFuture<?>> round = new LinkedHashMap<>();
            for (Deque<OutboxRecord> rows : waiting.values()) {
                CompletableFuture<?> sent = send(rows.peek());
                round.put(rows.peek(), sent);
                if (sent.isCompletedExceptionally() && isUnavailable(sent.exceptionNow())) {
                    break; // the producer just waited max.block.ms; don't wait that long again for every other key
                }
            }
            for (Map.Entry<OutboxRecord, CompletableFuture<?>> entry : round.entrySet()) {
                OutboxRecord row = entry.getKey();
                try {
                    entry.getValue().get();
                    published.add(row.id());
                    waiting.get(row.messageKey()).poll();
                } catch (ExecutionException e) {
                    recordFailure(row, e.getCause());
                    failed++;
                    waiting.remove(row.messageKey()); // its key's later events wait behind it
                    kafkaUnavailable |= isUnavailable(e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    kafkaUnavailable = true;
                }
            }
            waiting.values().removeIf(Deque::isEmpty);
        }

        if (!published.isEmpty()) {
            jdbc.sql("update outbox_events set published_at = now() where id in (:ids)").param("ids", published).update();
        }
        if (failed > 0) {
            log.warn("{} outbox event(s) not published{}; trying again on the next run", failed,
                    kafkaUnavailable ? " because Kafka is unavailable" : "");
        }
        return published.size();
    }

    private List<OutboxRecord> nextBatch() {
        return jdbc.sql("""
                select id, message_id, topic, message_key, event_type, payload::text as payload
                  from outbox_events
                 where published_at is null
                 order by id
                 limit :limit
                """)
                .param("limit", batchSize)
                .query(OutboxRecord.class)
                .list();
    }

    private CompletableFuture<?> send(OutboxRecord row) {
        ProducerRecord<String, String> record = new ProducerRecord<>(row.topic(), row.messageKey(), row.payload());
        record.headers().add(EventHeaders.MESSAGE_ID, row.messageId().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(EventHeaders.EVENT_TYPE, row.eventType().getBytes(StandardCharsets.UTF_8));
        try {
            return kafka.send(record);
        } catch (RuntimeException e) {
            // Refused straight away: no metadata within max.block.ms (Kafka unreachable), or the record is too large.
            return CompletableFuture.failedFuture(e);
        }
    }

    private void recordFailure(OutboxRecord row, Throwable cause) {
        String error = String.valueOf(rootCause(cause));
        jdbc.sql("update outbox_events set attempts = attempts + 1, last_error = :error where id = :id")
                .param("error", error.length() > 1000 ? error.substring(0, 1000) : error)
                .param("id", row.id())
                .update();
    }

    /** A Kafka timeout means the broker can't be reached; any other error is about that one record. */
    private static boolean isUnavailable(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof TimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable t = failure;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t;
    }

    record OutboxRecord(long id, UUID messageId, String topic, String messageKey, String eventType, String payload) {
    }
}
