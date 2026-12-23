package io.github.om781.ordersaga.platform.messaging;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Keeps the messaging tables small: deletes published outbox events and processed-message ids once they're old
 * enough. Unpublished events are never deleted, however old.
 *
 * <p>Processed ids must be kept longer than any duplicate can arrive. Kafka keeps messages for 7 days by default, so a
 * consumer that re-reads a topic from the start could see 7-day-old duplicates; the default here is 14 days.
 */
public class OutboxPurger {

    private static final Logger log = LoggerFactory.getLogger(OutboxPurger.class);

    private final JdbcClient jdbc;
    private final Duration publishedEventRetention;
    private final Duration processedMessageRetention;

    public OutboxPurger(JdbcClient jdbc, Duration publishedEventRetention, Duration processedMessageRetention) {
        this.jdbc = jdbc;
        this.publishedEventRetention = publishedEventRetention;
        this.processedMessageRetention = processedMessageRetention;
    }

    public void purge() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        int events = jdbc.sql("delete from outbox_events where published_at < :cutoff")
                .param("cutoff", now.minus(publishedEventRetention))
                .update();
        int messages = jdbc.sql("delete from processed_messages where processed_at < :cutoff")
                .param("cutoff", now.minus(processedMessageRetention))
                .update();
        if (events + messages > 0) {
            log.info("Purged {} published outbox event(s) and {} processed message id(s)", events, messages);
        }
    }
}
