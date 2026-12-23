package io.github.om781.ordersaga.order.ordering;

import static io.github.om781.ordersaga.order.KafkaTopics.header;
import static io.github.om781.ordersaga.order.KafkaTopics.recordsWithKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.order.TestcontainersConfiguration;
import io.github.om781.ordersaga.order.inventory.CatalogItem;
import io.github.om781.ordersaga.order.inventory.InventoryClient;
import io.github.om781.ordersaga.order.ordering.OrderEvents.OrderPlaced;
import io.github.om781.ordersaga.order.ordering.OrderService.RequestedLine;
import io.github.om781.ordersaga.platform.messaging.EventHeaders;
import io.github.om781.ordersaga.platform.messaging.OutboxWriter;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * The start of the saga against real PostgreSQL and Kafka: an order and its {@code OrderPlaced} event are saved
 * together or not at all, and the relay then publishes the event. inventory-service's price lookup is mocked.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OrderPlacementIT {

    @MockitoBean
    InventoryClient inventory;

    @MockitoSpyBean
    OutboxWriter outbox;

    @Autowired
    OrderService orderService;

    @Autowired
    OrderRepository orders;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ConsumerFactory<String, String> consumers;

    @BeforeEach
    void setUp() {
        given(inventory.findProducts(anyCollection()))
                .willReturn(List.of(new CatalogItem("KEYBOARD-MX", "Mechanical keyboard", new BigDecimal("89.00"), true)));
    }

    @Test
    void theOrderAndItsEventAreSavedTogetherAndTheEventReachesKafka() throws Exception {
        Order order = orderService.place("customer-1", List.of(new RequestedLine("KEYBOARD-MX", 2)));
        String key = order.getId().toString();

        assertThat(orders.findById(order.getId())).isPresent();
        assertThat(jdbc.sql("select event_type from outbox_events where message_key = :key").param("key", key).query(String.class).list())
                .containsExactly(OrderPlaced.TYPE);

        // The relay runs in the background every half second.
        ConsumerRecord<String, String> published = await().atMost(Duration.ofSeconds(15))
                .until(() -> recordsWithKey(consumers, OrderEvents.TOPIC, key), records -> !records.isEmpty())
                .getFirst();
        assertThat(header(published, EventHeaders.EVENT_TYPE)).isEqualTo(OrderPlaced.TYPE);
        assertThat(header(published, EventHeaders.MESSAGE_ID)).isNotBlank();
        JSONAssert.assertEquals("""
                {"orderId": "%s", "lines": [{"sku": "KEYBOARD-MX", "quantity": 2}]}
                """.formatted(key), published.value(), JSONCompareMode.LENIENT);
        await().atMost(Duration.ofSeconds(5)).until(() -> jdbc.sql("select published_at is not null from outbox_events where message_key = :key")
                .param("key", key).query(Boolean.class).single());
    }

    @Test
    void ifTheEventCannotBeSavedTheOrderIsNotSavedEither() {
        willThrow(new IllegalStateException("Simulated failure while writing the event")).given(outbox).append(any(), any(), any(), any());
        String customer = "customer-" + UUID.randomUUID();

        assertThatThrownBy(() -> orderService.place(customer, List.of(new RequestedLine("KEYBOARD-MX", 1))))
                .hasMessage("Simulated failure while writing the event");

        // save() had already run, but in the same transaction, which rolled back with the failed event.
        assertThat(orders.findTop50ByCustomerIdOrderByCreatedAtDesc(customer)).isEmpty();
    }
}
