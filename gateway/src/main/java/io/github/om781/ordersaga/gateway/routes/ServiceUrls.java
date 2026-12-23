package io.github.om781.ordersaga.gateway.routes;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the gateway forwards API calls. Values are in application.yml. */
@ConfigurationProperties("services")
public record ServiceUrls(String orderService, String inventoryService) {
}
