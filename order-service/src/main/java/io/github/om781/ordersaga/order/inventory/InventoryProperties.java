package io.github.om781.ordersaga.order.inventory;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where inventory-service is and how long to wait for it. Values are in application.yml.
 *
 * @param baseUrl inventory-service's root URL
 * @param connectTimeout how long to wait for a TCP connection
 * @param readTimeout how long to wait for a response once connected
 */
@ConfigurationProperties("inventory")
public record InventoryProperties(String baseUrl, Duration connectTimeout, Duration readTimeout) {
}
