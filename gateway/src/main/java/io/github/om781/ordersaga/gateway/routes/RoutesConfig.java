package io.github.om781.ordersaga.gateway.routes;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.removeRequestHeader;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.filter.TokenRelayFilterFunctions.tokenRelay;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The API routes, in Java rather than YAML. A mistyped YAML key silently drops a route, and the compiler catches a
 * mistyped method.
 *
 * <p>Each route does three things:
 * <ul>
 *   <li>forwards to its service</li>
 *   <li>adds {@code Authorization: Bearer <access token>} from the session (TokenRelay), refreshing the token first if
 *       it is about to expire</li>
 *   <li>strips the browser's cookies, so the session id and the CSRF token never leave the gateway</li>
 * </ul>
 * The services check the token themselves, so the gateway doesn't duplicate their role rules. {@code /internal/**} has
 * no route: it stays reachable only from inside the network.
 */
@Configuration(proxyBeanMethods = false)
public class RoutesConfig {

    @Bean
    RouterFunction<ServerResponse> orderServiceRoute(ServiceUrls services) {
        return route("order-service")
                .route(path("/api/orders/**", "/api/admin/orders/**"), http())
                .before(uri(services.orderService()))
                .before(removeRequestHeader(HttpHeaders.COOKIE))
                .before(removeRequestHeader("X-XSRF-TOKEN"))
                .filter(tokenRelay())
                .build();
    }

    @Bean
    RouterFunction<ServerResponse> inventoryServiceRoute(ServiceUrls services) {
        return route("inventory-service")
                .route(path("/api/products/**", "/api/admin/products/**"), http())
                .before(uri(services.inventoryService()))
                .before(removeRequestHeader(HttpHeaders.COOKIE))
                .before(removeRequestHeader("X-XSRF-TOKEN"))
                .filter(tokenRelay())
                .build();
    }
}
