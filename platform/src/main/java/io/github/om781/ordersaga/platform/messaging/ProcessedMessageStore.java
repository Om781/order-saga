package io.github.om781.ordersaga.platform.messaging;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The message ids this service has already processed, in the {@code processed_messages} table. It makes consumers
 * idempotent: Kafka delivers at least once, and this turns that into "effectively once".
 *
 * <p>A consumer calls {@link #markProcessed} first, in the same transaction as its own change:
 * <ul>
 *   <li>If the change rolls back, so does the mark, and the redelivered message is processed again.</li>
 *   <li>If the same message arrives twice at once (say, during a consumer rebalance), the second insert waits on the
 *       primary key until the first transaction ends, then finds the row and reports a duplicate.</li>
 * </ul>
 */
public class ProcessedMessageStore {

    private final JdbcClient jdbc;

    public ProcessedMessageStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return {@code true} the first time this message is seen; {@code false} for a duplicate, which the caller skips
     * @throws IllegalStateException if no transaction is active, because the mark must commit together with the change
     */
    public boolean markProcessed(UUID messageId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("A message must be marked processed in the transaction that processes it");
        }
        return jdbc.sql("insert into processed_messages (message_id) values (:messageId) on conflict do nothing")
                .param("messageId", messageId)
                .update() == 1;
    }
}
