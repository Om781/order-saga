package io.github.om781.ordersaga.platform.messaging;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Records an event in the {@code outbox_events} table, inside the caller's database transaction. The
 * {@link OutboxRelay} publishes it to Kafka afterwards.
 *
 * <p>This is the transactional outbox. Writing to the database and sending to Kafka directly would be two separate
 * writes ("dual write"), and a crash between them either loses the event or announces a change that was rolled back.
 * Here the event is part of the same commit as the change it describes: both happen, or neither does.
 */
public class OutboxWriter {

    private final JdbcClient jdbc;
    private final EventJson json;

    public OutboxWriter(JdbcClient jdbc, EventJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /**
     * @param topic the Kafka topic to publish to
     * @param key the record key: the id of the aggregate the event is about, which keeps its events in order
     * @param eventType sent as the {@value EventHeaders#EVENT_TYPE} header
     * @param payload written as JSON
     * @return the message id consumers will see
     * @throws IllegalStateException if no transaction is active: an event written on its own could describe a change
     *         that never commits
     */
    public UUID append(String topic, String key, String eventType, Object payload) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Outbox events must be written in the transaction that makes the change they describe");
        }
        UUID messageId = UUID.randomUUID();
        jdbc.sql("""
                insert into outbox_events (message_id, topic, message_key, event_type, payload)
                values (:messageId, :topic, :key, :eventType, cast(:payload as json))
                """)
                .param("messageId", messageId)
                .param("topic", topic)
                .param("key", key)
                .param("eventType", eventType)
                .param("payload", json.write(payload))
                .update();
        return messageId;
    }
}
