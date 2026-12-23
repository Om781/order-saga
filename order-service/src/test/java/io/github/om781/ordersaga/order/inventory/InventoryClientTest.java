package io.github.om781.ordersaga.order.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

import java.net.ConnectException;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Checks the HTTP contract with inventory-service and that every way the call can fail becomes one
 * {@link InventoryUnavailableException}. Authentication itself is covered against a real Keycloak in KeycloakAuthIT.
 */
class InventoryClientTest {

    private static final String LOOKUP = "http://inventory/internal/products?sku=KEYBOARD-MX&sku=MOUSE-WL";

    MockRestServiceServer server;
    InventoryClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://inventory");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new InventoryClient(builder.build());
    }

    @Test
    void asksForAllSkusInOneCallAndReadsTheCatalogue() {
        server.expect(requestTo(LOOKUP)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("""
                [{"sku": "KEYBOARD-MX", "name": "Mechanical keyboard", "price": 89.00, "active": true},
                 {"sku": "MOUSE-WL", "name": "Wireless mouse", "price": 29.50, "active": false}]
                """, MediaType.APPLICATION_JSON));

        List<CatalogItem> items = client.findProducts(List.of("KEYBOARD-MX", "MOUSE-WL"));

        assertThat(items).extracting(CatalogItem::sku, CatalogItem::active)
                .containsExactly(tuple("KEYBOARD-MX", true), tuple("MOUSE-WL", false));
        server.verify();
    }

    @Test
    void aServerErrorMeansInventoryIsUnavailable() {
        server.expect(requestTo(LOOKUP)).andRespond(withServerError());

        assertUnavailable();
    }

    @Test
    void rejectedCredentialsMeanInventoryIsUnavailable() {
        server.expect(requestTo(LOOKUP)).andRespond(withUnauthorizedRequest());

        assertUnavailable();
    }

    @Test
    void aConnectionFailureMeansInventoryIsUnavailable() {
        server.expect(requestTo(LOOKUP)).andRespond(withException(new ConnectException("Connection refused")));

        assertUnavailable();
    }

    @Test
    void noTokenFromKeycloakMeansInventoryIsUnavailable() {
        server.expect(requestTo(LOOKUP)).andRespond(request -> {
            throw new OAuth2AuthorizationException(new OAuth2Error("invalid_token_response"));
        });

        assertUnavailable();
    }

    private void assertUnavailable() {
        assertThatThrownBy(() -> client.findProducts(List.of("KEYBOARD-MX", "MOUSE-WL")))
                .isInstanceOf(InventoryUnavailableException.class);
    }
}
