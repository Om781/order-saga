package io.github.om781.ordersaga.platform.messaging;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code messaging.*}. The defaults suit both services, so neither application.yml sets them.
 *
 * @param schedulingEnabled run the relay and the purge in the background (tests switch it off to run them by hand)
 * @param relayInterval pause between relay runs; also the usual delay before a new event reaches Kafka
 * @param relayBatchSize events per relay transaction
 * @param publishedEventRetention how long published outbox events are kept
 * @param processedMessageRetention how long processed message ids are kept for spotting duplicates
 * @param purgeInterval pause between purges
 */
@ConfigurationProperties("messaging")
public record MessagingProperties(
        @DefaultValue("true") boolean schedulingEnabled,
        @DefaultValue("500ms") Duration relayInterval,
        @DefaultValue("100") int relayBatchSize,
        @DefaultValue("7d") Duration publishedEventRetention,
        @DefaultValue("14d") Duration processedMessageRetention,
        @DefaultValue("1h") Duration purgeInterval) {
}
