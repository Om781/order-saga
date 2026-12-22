package io.github.om781.ordersaga.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.om781.ordersaga.inventory.catalog.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Boots the whole service against a real PostgreSQL. This catches what slice tests can't: Flyway migrations that
 * don't match the JPA mappings ({@code ddl-auto=validate} fails the context), and security rules as wired in the app.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class InventoryApplicationIT {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    ProductRepository products;

    @Test
    void startsWithMigratedSchemaAndDemoCatalogue() {
        assertThat(products.findAllByActiveTrueOrderBySku()).extracting("sku")
                .contains("KEYBOARD-MX", "MOUSE-WL", "MONITOR-27", "HUB-USBC", "CABLE-HDMI");
    }

    @Test
    void healthIsPublicButTheApiIsNot() {
        assertThat(mvc.get().uri("/actuator/health")).hasStatusOk();
        assertThat(mvc.get().uri("/api/products")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.get().uri("/internal/products?sku=KEYBOARD-MX")).hasStatus(HttpStatus.UNAUTHORIZED);
    }
}
