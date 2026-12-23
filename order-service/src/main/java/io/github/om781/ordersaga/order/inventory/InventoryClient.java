package io.github.om781.ordersaga.order.inventory;

import java.util.Collection;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Calls inventory-service's internal API. The {@link RestClient} it's given (see {@link InventoryClientConfig})
 * already adds order-service's client-credentials token and enforces timeouts.
 */
public class InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(InventoryClient.class);

    private static final ParameterizedTypeReference<List<CatalogItem>> CATALOG_ITEMS = new ParameterizedTypeReference<>() {
    };

    private final RestClient restClient;

    public InventoryClient(RestClient restClient) {
        this.restClient = restClient;
    }

    /**
     * Name, price and active flag of each requested SKU, in one call. SKUs that inventory doesn't know are simply
     * missing from the result.
     *
     * @throws InventoryUnavailableException if inventory-service can't be reached, times out, returns an error, or a
     *         token can't be obtained from Keycloak
     */
    public List<CatalogItem> findProducts(Collection<String> skus) {
        try {
            List<CatalogItem> items = restClient.get()
                    .uri(uri -> uri.path("/internal/products").queryParam("sku", skus).build())
                    .retrieve()
                    .body(CATALOG_ITEMS);
            return items == null ? List.of() : items;
        } catch (RestClientException | OAuth2AuthorizationException e) {
            log.warn("Inventory lookup failed: {}", e.toString());
            throw new InventoryUnavailableException(e);
        }
    }
}
