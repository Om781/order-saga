package io.github.om781.ordersaga.inventory.reservation;

import static io.github.om781.ordersaga.inventory.KafkaTopics.header;
import static io.github.om781.ordersaga.inventory.KafkaTopics.recordsWithKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.inventory.TestcontainersConfiguration;
import io.github.om781.ordersaga.inventory.catalog.Product;
import io.github.om781.ordersaga.inventory.catalog.ProductRepository;
import io.github.om781.ordersaga.inventory.reservation.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.inventory.reservation.OrderEvents.OrderPlaced;
import io.github.om781.ordersaga.platform.messaging.EventHeaders;
import io.github.om781.ordersaga.platform.messaging.MessagingConfiguration;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * inventory-service's whole part of the saga on real Kafka: an {@code OrderPlaced} sent to {@code order.events.v1}
 * comes back as an answer on {@code inventory.events.v1}, through the listener, the handler, the outbox and the relay.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OrderEventsListenerIT {

    @Autowired
    ProductRepository products;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    ConsumerFactory<String, String> consumers;

    @Test
    void anOrderPlacedOnKafkaIsAnsweredOnKafka() {
        String sku = "TEST-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        products.save(Product.create(sku, "Test product", new BigDecimal("10.00"), 5));
        UUID orderId = UUID.randomUUID();

        send(orderId, UUID.randomUUID(), """
                {"orderId": "%s", "lines": [{"sku": "%s", "quantity": 2}], "placedAt": "2026-12-23T10:15:30Z"}""".formatted(orderId, sku));

        ConsumerRecord<String, String> answer = await().atMost(Duration.ofSeconds(30))
                .until(() -> recordsWithKey(consumers, InventoryEvents.TOPIC, orderId.toString()), records -> !records.isEmpty())
                .getFirst();
        assertThat(header(answer, EventHeaders.EVENT_TYPE)).isEqualTo(StockReserved.TYPE);
        assertThat(answer.value()).contains(orderId.toString());
        assertThat(products.findById(sku).orElseThrow().getAvailable()).isEqualTo(3);
    }

    @Test
    void anOrderThatBreaksTheContractGoesToTheDeadLetterTopic() {
        UUID orderId = UUID.randomUUID();
        UUID messageId = UUID.randomUUID();

        send(orderId, messageId, """
                {"orderId": "%s", "lines": [], "placedAt": "2026-12-23T10:15:30Z"}""".formatted(orderId));

        String deadLetterTopic = MessagingConfiguration.deadLetterTopic(OrderEvents.TOPIC);
        List<ConsumerRecord<String, String>> dead = await().atMost(Duration.ofSeconds(30))
                .until(() -> recordsWithKey(consumers, deadLetterTopic, orderId.toString()), records -> !records.isEmpty());
        assertThat(header(dead.getFirst(), EventHeaders.MESSAGE_ID)).isEqualTo(messageId.toString());
        assertThat(recordsWithKey(consumers, InventoryEvents.TOPIC, orderId.toString())).as("no answer").isEmpty();
    }

    private void send(UUID orderId, UUID messageId, String payload) {
        ProducerRecord<String, String> record = new ProducerRecord<>(OrderEvents.TOPIC, orderId.toString(), payload);
        record.headers().add(EventHeaders.MESSAGE_ID, messageId.toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(EventHeaders.EVENT_TYPE, OrderPlaced.TYPE.getBytes(StandardCharsets.UTF_8));
        kafka.send(record).join();
    }
}
