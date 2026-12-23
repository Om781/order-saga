package io.github.om781.ordersaga.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where Keycloak is, and the gateway's client in the shop realm. Values are in application.yml.
 *
 * <p>Keycloak has two addresses in Docker. The browser reaches it at {@code publicUrl} (localhost:8080), and the
 * gateway reaches it at {@code internalUrl} (keycloak:8080). Outside Docker they are the same.
 *
 * @param publicUrl where browsers reach Keycloak; also the issuer in every token
 * @param internalUrl where the gateway itself reaches Keycloak
 */
@ConfigurationProperties("keycloak")
public record KeycloakProperties(String publicUrl, String internalUrl, String realm, String clientId, String clientSecret) {

    String publicRealmUrl() {
        return publicUrl + "/realms/" + realm;
    }

    String internalRealmUrl() {
        return internalUrl + "/realms/" + realm;
    }
}
