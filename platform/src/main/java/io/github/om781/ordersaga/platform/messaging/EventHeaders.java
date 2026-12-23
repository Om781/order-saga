package io.github.om781.ordersaga.platform.messaging;

/**
 * Kafka headers that every event carries. The record key is the id of the aggregate the event is about (the order
 * id), so all events of one order land on the same partition and are consumed in order.
 */
public final class EventHeaders {

    /** Unique per event and the same on every redelivery, so consumers can recognise duplicates. */
    public static final String MESSAGE_ID = "message-id";

    /**
     * What the payload is, for example {@code OrderPlaced}. Consumers choose their payload type from it, so no Java
     * class names travel between services.
     */
    public static final String EVENT_TYPE = "event-type";

    private EventHeaders() {
    }
}
