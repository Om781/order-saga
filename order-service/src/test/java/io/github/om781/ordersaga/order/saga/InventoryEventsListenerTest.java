package io.github.om781.ordersaga.order.saga;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.verifyNoInteractions;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.order.saga.InventoryEvents.StockRejected;
import io.github.om781.ordersaga.order.saga.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.platform.messaging.EventHeaders;
import io.github.om781.ordersaga.platform.messaging.EventJson;
import io.github.om781.ordersaga.platform.messaging.UnprocessableMessageException;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

/** Which answer goes where. Applying it is StockReplyHandler's job, checked against a real database in the IT. */
@ExtendWith(MockitoExtension.class)
class InventoryEventsListenerTest {

    private static final UUID MESSAGE_ID = UUID.randomUUID();
    private static final UUID ORDER_ID = UUID.randomUUID();

    @Mock
    StockReplyHandler handler;

    InventoryEventsListener listener;

    @BeforeEach
    void setUp() {
        listener = new InventoryEventsListener(handler, new EventJson(JsonMapper.builder().build()));
    }

    @Test
    void passesEachAnswerToTheHandler() {
        listener.on(record(StockReserved.TYPE, """
                {"orderId": "%s", "reservedAt": "2026-12-23T10:15:31Z"}""".formatted(ORDER_ID)));
        listener.on(record(StockRejected.TYPE, """
                {"orderId": "%s", "reason": "Not enough stock for MONITOR-27", "skus": ["MONITOR-27"]}""".formatted(ORDER_ID)));

        then(handler).should().stockReserved(MESSAGE_ID, new StockReserved(ORDER_ID, Instant.parse("2026-12-23T10:15:31Z")));
        then(handler).should().stockRejected(MESSAGE_ID, new StockRejected(ORDER_ID, "Not enough stock for MONITOR-27",
                List.of("MONITOR-27"), null));
    }

    @Test
    void skipsEventTypesItDoesNotKnow() {
        listener.on(record("StockCounted", "{\"anything\": true}"));

        verifyNoInteractions(handler);
    }

    @Test
    void anAnswerWithoutAnOrderIdCanNeverBeProcessed() {
        assertThatThrownBy(() -> listener.on(record(StockRejected.TYPE, "{\"reason\": \"Not enough stock\"}")))
                .isInstanceOf(UnprocessableMessageException.class);
        verifyNoInteractions(handler);
    }

    private static ConsumerRecord<String, String> record(String type, String payload) {
        ConsumerRecord<String, String> record = new ConsumerRecord<>(InventoryEvents.TOPIC, 0, 0, ORDER_ID.toString(), payload);
        record.headers().add(EventHeaders.MESSAGE_ID, MESSAGE_ID.toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(EventHeaders.EVENT_TYPE, type.getBytes(StandardCharsets.UTF_8));
        return record;
    }
}
