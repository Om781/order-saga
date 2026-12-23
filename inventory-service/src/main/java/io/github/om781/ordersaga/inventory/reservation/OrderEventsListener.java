package io.github.om781.ordersaga.inventory.reservation;

import io.github.om781.ordersaga.inventory.reservation.OrderEvents.OrderPlaced;
import io.github.om781.ordersaga.platform.messaging.EventJson;
import io.github.om781.ordersaga.platform.messaging.IncomingEvent;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Reads order events from Kafka and hands placed orders to {@link OrderPlacedHandler}. Failures are handled by the
 * platform's error handler: retried a few times, then moved to {@code order.events.v1.dlt}.
 */
@Component
public class OrderEventsListener {

    private static final Logger log = LoggerFactory.getLogger(OrderEventsListener.class);

    private final OrderPlacedHandler handler;
    private final EventJson json;

    public OrderEventsListener(OrderPlacedHandler handler, EventJson json) {
        this.handler = handler;
        this.json = json;
    }

    @KafkaListener(topics = OrderEvents.TOPIC)
    public void on(ConsumerRecord<String, String> record) {
        IncomingEvent event = IncomingEvent.from(record);
        if (OrderPlaced.TYPE.equals(event.type())) {
            handler.handle(event.messageId(), json.read(event, OrderPlaced.class));
        } else {
            // Event types added to the topic later are skipped, so order-service can add events without breaking this one.
            log.debug("Skipping {} {}: not an event inventory-service handles", event.type(), event.messageId());
        }
    }
}
