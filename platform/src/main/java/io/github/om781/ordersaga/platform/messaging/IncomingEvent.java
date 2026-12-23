package io.github.om781.ordersaga.platform.messaging;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

/**
 * An event as a consumer receives it: the message id and event type from the headers, the key, and the JSON payload
 * still unparsed, because the type decides what to parse it into.
 */
public record IncomingEvent(UUID messageId, String type, String key, String payload) {

    /**
     * @throws UnprocessableMessageException if a header is missing or the message id isn't a UUID
     */
    public static IncomingEvent from(ConsumerRecord<String, String> record) {
        String messageId = header(record, EventHeaders.MESSAGE_ID);
        try {
            return new IncomingEvent(UUID.fromString(messageId), header(record, EventHeaders.EVENT_TYPE), record.key(), record.value());
        } catch (IllegalArgumentException e) {
            throw new UnprocessableMessageException("The " + EventHeaders.MESSAGE_ID + " header isn't a UUID: " + messageId, e);
        }
    }

    private static String header(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            throw new UnprocessableMessageException("No " + name + " header on " + record.topic() + "-" + record.partition()
                    + "@" + record.offset());
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
