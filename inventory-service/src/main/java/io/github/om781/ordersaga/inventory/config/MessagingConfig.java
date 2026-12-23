package io.github.om781.ordersaga.inventory.config;

import io.github.om781.ordersaga.inventory.reservation.InventoryEvents;
import io.github.om781.ordersaga.inventory.reservation.OrderEvents;
import io.github.om781.ordersaga.platform.messaging.MessagingConfiguration;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.config.TopicBuilder;

/**
 * The outbox, relay and dedupe store from the platform module, and the topics inventory-service uses. The broker
 * doesn't create topics on first use (see compose.yaml), so they are declared here; Spring creates any that are
 * missing at startup. order-service declares the same two main topics, so whichever service starts first creates them.
 */
@Configuration(proxyBeanMethods = false)
@Import(MessagingConfiguration.class)
public class MessagingConfig {

    /**
     * The most consumers that can share a topic. It is set once: adding partitions later sends an order's new events
     * to a different partition than its old ones, which breaks their order.
     */
    static final int PARTITIONS = 3;

    @Bean
    NewTopic orderEvents() {
        return TopicBuilder.name(OrderEvents.TOPIC).partitions(PARTITIONS).build();
    }

    @Bean
    NewTopic inventoryEvents() {
        return TopicBuilder.name(InventoryEvents.TOPIC).partitions(PARTITIONS).build();
    }

    /** Where placed orders go when they can't be processed. The same partition count keeps each one's partition. */
    @Bean
    NewTopic orderEventsDeadLetters() {
        return TopicBuilder.name(MessagingConfiguration.deadLetterTopic(OrderEvents.TOPIC)).partitions(PARTITIONS).build();
    }
}
