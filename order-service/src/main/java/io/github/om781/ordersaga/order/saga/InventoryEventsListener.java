package io.github.om781.ordersaga.order.saga;

import io.github.om781.ordersaga.order.saga.InventoryEvents.StockRejected;
import io.github.om781.ordersaga.order.saga.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.platform.messaging.EventJson;
import io.github.om781.ordersaga.platform.messaging.IncomingEvent;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Reads inventory's answers from Kafka and hands them to {@link StockReplyHandler}. Failures are handled by the
 * platform's error handler: retried a few times, then moved to {@code inventory.events.v1.dlt}.
 */
@Component
public class InventoryEventsListener {

    private static final Logger log = LoggerFactory.getLogger(InventoryEventsListener.class);

    private final StockReplyHandler handler;
    private final EventJson json;

    public InventoryEventsListener(StockReplyHandler handler, EventJson json) {
        this.handler = handler;
        this.json = json;
    }

    @KafkaListener(topics = InventoryEvents.TOPIC)
    public void on(ConsumerRecord<String, String> record) {
        IncomingEvent event = IncomingEvent.from(record);
        switch (event.type()) {
            case StockReserved.TYPE -> handler.stockReserved(event.messageId(), json.read(event, StockReserved.class));
            case StockRejected.TYPE -> handler.stockRejected(event.messageId(), json.read(event, StockRejected.class));
            // Event types added to the topic later are skipped, so inventory can add events without breaking this service.
            default -> log.debug("Skipping {} {}: not an event order-service handles", event.type(), event.messageId());
        }
    }
}
