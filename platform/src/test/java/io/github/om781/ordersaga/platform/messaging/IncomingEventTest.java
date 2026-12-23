package io.github.om781.ordersaga.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Turning a Kafka record into an event, and every way that can fail without hope of a retry helping. */
class IncomingEventTest {

    private static final UUID MESSAGE_ID = UUID.fromString("4f8b1c7e-2a1d-4c3b-9e5f-6a7b8c9d0e1f");

    private final EventJson json = new EventJson(JsonMapper.builder().build());

    record Greeting(String text) {

        Greeting {
            Objects.requireNonNull(text, "text");
        }
    }

    @Test
    void readsTheIdAndTypeFromTheHeaders() {
        IncomingEvent event = IncomingEvent.from(record("{\"text\": \"hi\"}", MESSAGE_ID.toString(), "Greeting"));

        assertThat(event.messageId()).isEqualTo(MESSAGE_ID);
        assertThat(event.type()).isEqualTo("Greeting");
        assertThat(event.key()).isEqualTo("key-1");
        assertThat(json.read(event, Greeting.class)).isEqualTo(new Greeting("hi"));
    }

    @Test
    void aMissingOrMalformedHeaderIsUnprocessable() {
        assertThatThrownBy(() -> IncomingEvent.from(record("{}", null, "Greeting")))
                .isInstanceOf(UnprocessableMessageException.class).hasMessageContaining(EventHeaders.MESSAGE_ID);
        assertThatThrownBy(() -> IncomingEvent.from(record("{}", MESSAGE_ID.toString(), null)))
                .isInstanceOf(UnprocessableMessageException.class).hasMessageContaining(EventHeaders.EVENT_TYPE);
        assertThatThrownBy(() -> IncomingEvent.from(record("{}", "not-a-uuid", "Greeting")))
                .isInstanceOf(UnprocessableMessageException.class);
    }

    @Test
    void aPayloadThatDoesNotFitIsUnprocessable() {
        assertThatThrownBy(() -> read("this is not JSON")).isInstanceOf(UnprocessableMessageException.class);
        assertThatThrownBy(() -> read(null)).isInstanceOf(UnprocessableMessageException.class);
        assertThatThrownBy(() -> read("null")).isInstanceOf(UnprocessableMessageException.class);
        // Valid JSON, but the record's constructor refuses it.
        assertThatThrownBy(() -> read("{}")).isInstanceOf(UnprocessableMessageException.class);
    }

    private Greeting read(String payload) {
        return json.read(new IncomingEvent(MESSAGE_ID, "Greeting", "key-1", payload), Greeting.class);
    }

    private static ConsumerRecord<String, String> record(String value, String messageId, String type) {
        ConsumerRecord<String, String> record = new ConsumerRecord<>("topic", 0, 0, "key-1", value);
        if (messageId != null) {
            record.headers().add(EventHeaders.MESSAGE_ID, messageId.getBytes(StandardCharsets.UTF_8));
        }
        if (type != null) {
            record.headers().add(EventHeaders.EVENT_TYPE, type.getBytes(StandardCharsets.UTF_8));
        }
        return record;
    }
}
