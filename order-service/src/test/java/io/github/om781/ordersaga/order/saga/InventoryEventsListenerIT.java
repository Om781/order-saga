package io.github.om781.ordersaga.order.saga;

import static io.github.om781.ordersaga.order.KafkaTopics.header;
import static io.github.om781.ordersaga.order.KafkaTopics.recordsWithKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.order.TestcontainersConfiguration;
import io.github.om781.ordersaga.order.ordering.Order;
import io.github.om781.ordersaga.order.ordering.OrderLine;
import io.github.om781.ordersaga.order.ordering.OrderRepository;
import io.github.om781.ordersaga.order.ordering.OrderStatus;
import io.github.om781.ordersaga.order.saga.InventoryEvents.StockRejected;
import io.github.om781.ordersaga.order.saga.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.platform.messaging.EventHeaders;
import io.github.om781.ordersaga.platform.messaging.MessagingConfiguration;
import io.github.om781.ordersaga.platform.messaging.ProcessedMessageStore;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * The end of the saga against real PostgreSQL and Kafka: inventory's answers arrive on Kafka and decide the order.
 * The answers are sent by the test, exactly as inventory-service would send them.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class InventoryEventsListenerIT {

    /** Retrying an unprocessable message would take 0.5 + 1 + 2 + 4 seconds before it reached the dead-letter topic. */
    private static final Duration NO_RETRIES = Duration.ofSeconds(5);

    @MockitoSpyBean
    ProcessedMessageStore processed;

    @Autowired
    OrderRepository orders;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    ConsumerFactory<String, String> consumers;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @BeforeEach
    void waitForTheListener() {
        // The consumer group's first join takes a few seconds; the timing checks below must measure processing only.
        await().atMost(Duration.ofSeconds(30)).until(() -> listeners.getListenerContainers().stream()
                .allMatch(container -> container.getAssignedPartitions() != null && container.getAssignedPartitions().size() == 3));
    }

    @Test
    void stockReservedConfirmsTheOrder() {
        UUID orderId = pendingOrder();

        send(StockReserved.TYPE, orderId, UUID.randomUUID(), reserved(orderId));

        await().atMost(Duration.ofSeconds(15)).until(() -> order(orderId).getStatus() == OrderStatus.CONFIRMED);
    }

    @Test
    void stockRejectedRejectsTheOrderWithTheReason() {
        UUID orderId = pendingOrder();

        send(StockRejected.TYPE, orderId, UUID.randomUUID(), rejected(orderId));

        await().atMost(Duration.ofSeconds(15)).until(() -> order(orderId).getStatus() == OrderStatus.REJECTED);
        assertThat(order(orderId).getRejectionReason()).isEqualTo("Not enough stock for MONITOR-27");
    }

    @Test
    void aRedeliveredAnswerChangesTheOrderOnlyOnce() {
        UUID orderId = pendingOrder();
        UUID messageId = UUID.randomUUID();

        send(StockReserved.TYPE, orderId, messageId, reserved(orderId));
        send(StockReserved.TYPE, orderId, messageId, reserved(orderId));

        // Both deliveries arrived; the second one found its message id already processed.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> then(processed).should(times(2)).markProcessed(messageId));
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        assertThat(order(orderId).getVersion()).as("updates since the order was created").isEqualTo(1);
    }

    @Test
    void anUnreadableAnswerGoesStraightToTheDeadLetterTopic() {
        UUID orderId = pendingOrder();
        UUID messageId = UUID.randomUUID();

        send(StockReserved.TYPE, orderId, messageId, "this is not JSON");

        ConsumerRecord<String, String> dead = deadLetter(orderId, messageId, NO_RETRIES);
        assertThat(dead.value()).isEqualTo("this is not JSON");
        assertThat(failureHeaders(dead)).contains("UnprocessableMessageException");
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void anAnswerThatContradictsTheFirstOneIsDeadLetteredAndChangesNothing() {
        UUID orderId = pendingOrder();
        send(StockReserved.TYPE, orderId, UUID.randomUUID(), reserved(orderId));
        await().atMost(Duration.ofSeconds(15)).until(() -> order(orderId).getStatus() == OrderStatus.CONFIRMED);

        UUID contradiction = UUID.randomUUID();
        send(StockRejected.TYPE, orderId, contradiction, rejected(orderId));

        assertThat(failureHeaders(deadLetter(orderId, contradiction, NO_RETRIES))).contains("already CONFIRMED");
        assertThat(order(orderId).getStatus()).isEqualTo(OrderStatus.CONFIRMED);
    }

    private UUID pendingOrder() {
        Order order = Order.place("customer-1", List.of(new OrderLine("MONITOR-27", "27-inch monitor", new BigDecimal("249.00"), 1)));
        return orders.save(order).getId();
    }

    private Order order(UUID orderId) {
        return orders.findById(orderId).orElseThrow();
    }

    private void send(String type, UUID orderId, UUID messageId, String payload) {
        ProducerRecord<String, String> record = new ProducerRecord<>(InventoryEvents.TOPIC, orderId.toString(), payload);
        record.headers().add(EventHeaders.MESSAGE_ID, messageId.toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(EventHeaders.EVENT_TYPE, type.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).join();
    }

    private ConsumerRecord<String, String> deadLetter(UUID orderId, UUID messageId, Duration within) {
        String deadLetterTopic = MessagingConfiguration.deadLetterTopic(InventoryEvents.TOPIC);
        return await().atMost(within)
                .until(() -> recordsWithKey(consumers, deadLetterTopic, orderId.toString()).stream()
                        .filter(record -> messageId.toString().equals(header(record, EventHeaders.MESSAGE_ID)))
                        .toList(), records -> !records.isEmpty())
                .getFirst();
    }

    /** The exception details the dead-letter publisher adds as {@code kafka_dlt-exception-*} headers. */
    private static String failureHeaders(ConsumerRecord<String, String> record) {
        StringBuilder details = new StringBuilder();
        record.headers().forEach(header -> {
            if (header.key().startsWith("kafka_dlt-exception")) {
                details.append(new String(header.value(), StandardCharsets.UTF_8)).append('\n');
            }
        });
        return details.toString();
    }

    private static String reserved(UUID orderId) {
        return """
                {"orderId": "%s", "reservedAt": "2026-12-23T10:15:31Z"}""".formatted(orderId);
    }

    private static String rejected(UUID orderId) {
        return """
                {"orderId": "%s", "reason": "Not enough stock for MONITOR-27", "skus": ["MONITOR-27"], "rejectedAt": "2026-12-23T10:15:31Z"}"""
                .formatted(orderId);
    }
}
