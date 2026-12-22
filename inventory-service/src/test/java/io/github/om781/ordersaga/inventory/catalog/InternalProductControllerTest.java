package io.github.om781.ordersaga.inventory.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.util.List;

import io.github.om781.ordersaga.inventory.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(InternalProductController.class)
@Import(SecurityConfig.class)
class InternalProductControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    ProductService productService;

    @Test
    void peopleCannotCallTheInternalApiEvenAsAdmin() {
        assertThat(mvc.get().uri("/internal/products?sku=KEYBOARD-MX").with(role("ADMIN")))
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void returnsPricesButNotStockLevelsToOrderService() {
        given(productService.productsBySku(List.of("KEYBOARD-MX", "MOUSE-WL"))).willReturn(List.of(
                Product.create("KEYBOARD-MX", "Mechanical keyboard", new BigDecimal("89.00"), 25),
                Product.create("MOUSE-WL", "Wireless mouse", new BigDecimal("29.50"), 50)));

        assertThat(mvc.get().uri("/internal/products?sku=KEYBOARD-MX&sku=MOUSE-WL").with(role("INVENTORY_READER")))
                .hasStatusOk()
                .bodyJson()
                .hasPathSatisfying("$[1].price", price -> assertThat(price).asNumber().isEqualTo(29.5))
                .doesNotHavePath("$[0].available");
    }

    @Test
    void requiresAtLeastOneSku() {
        assertThat(mvc.get().uri("/internal/products").with(role("INVENTORY_READER")))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    private static JwtRequestPostProcessor role(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
