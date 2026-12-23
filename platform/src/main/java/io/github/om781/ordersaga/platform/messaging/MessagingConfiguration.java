package io.github.om781.ordersaga.platform.messaging;

import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.databind.json.JsonMapper;

/**
 * The messaging building blocks, for a service to {@code @Import}: outbox writer, relay and purge, the
 * processed-message store, and how Kafka listeners handle failures.
 *
 * <p>The service provides the database tables (see its Flyway migrations) and declares its topics, including a
 * {@link #deadLetterTopic dead-letter topic} for each topic it consumes.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(MessagingProperties.class)
public class MessagingConfiguration {

    /** Where a consumed topic's failed messages go: {@code order.events.v1} becomes {@code order.events.v1.dlt}. */
    public static String deadLetterTopic(String topic) {
        return topic + ".dlt";
    }

    @Bean
    EventJson eventJson(JsonMapper jsonMapper) {
        return new EventJson(jsonMapper);
    }

    @Bean
    OutboxWriter outboxWriter(JdbcClient jdbc, EventJson eventJson) {
        return new OutboxWriter(jdbc, eventJson);
    }

    @Bean
    OutboxRelay outboxRelay(JdbcClient jdbc, KafkaTemplate<String, String> kafka, PlatformTransactionManager transactionManager,
            MessagingProperties properties) {
        return new OutboxRelay(jdbc, kafka, transactionManager, properties.relayBatchSize());
    }

    @Bean
    OutboxPurger outboxPurger(JdbcClient jdbc, MessagingProperties properties) {
        return new OutboxPurger(jdbc, properties.publishedEventRetention(), properties.processedMessageRetention());
    }

    @Bean
    ProcessedMessageStore processedMessageStore(JdbcClient jdbc) {
        return new ProcessedMessageStore(jdbc);
    }

    /**
     * Spring Boot gives this to every {@code @KafkaListener}. A failing message is retried in place four times, with
     * pauses growing from 0.5 to 4 seconds, because a database blip or an optimistic-lock conflict usually clears.
     * Then it moves to the dead-letter topic, so it stops blocking the messages behind it on its partition.
     *
     * <p>{@link UnprocessableMessageException} skips the retries: unreadable JSON stays unreadable. Retries are
     * blocking on purpose. Non-blocking retry topics would let later events of the same order overtake the failing one.
     */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka) {
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafka,
                (record, exception) -> new TopicPartition(deadLetterTopic(record.topic()), record.partition()));
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2.0);
        backOff.setMaxInterval(5_000);
        backOff.setMaxAttempts(4);
        DefaultErrorHandler errorHandler = new DefaultErrorHandler(deadLetters, backOff);
        errorHandler.addNotRetryableExceptions(UnprocessableMessageException.class);
        return errorHandler;
    }

    @Bean
    @ConditionalOnBooleanProperty(name = "messaging.scheduling-enabled", matchIfMissing = true)
    SchedulingConfigurer messagingSchedule(OutboxRelay relay, OutboxPurger purger, MessagingProperties properties) {
        // Fixed delay, not fixed rate: a slow run (Kafka down) is never overlapped by the next one.
        return tasks -> {
            tasks.addFixedDelayTask(relay::publishPending, properties.relayInterval());
            tasks.addFixedDelayTask(purger::purge, properties.purgeInterval());
        };
    }
}
