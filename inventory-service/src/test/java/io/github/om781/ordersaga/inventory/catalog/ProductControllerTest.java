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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(ProductController.class)
@Import(SecurityConfig.class)
class ProductControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    ProductService productService;

    @Test
    void rejectsRequestsWithoutAToken() {
        assertThat(mvc.get().uri("/api/products")).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void rejectsTokensWithoutACatalogueRole() {
        assertThat(mvc.get().uri("/api/products").with(jwt())).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void listsActiveProductsForCustomers() {
        given(productService.activeProducts())
                .willReturn(List.of(Product.create("KEYBOARD-MX", "Mechanical keyboard", new BigDecimal("89.00"), 25)));

        assertThat(mvc.get().uri("/api/products").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$[0].sku").isEqualTo("KEYBOARD-MX");
    }

    @Test
    void deniesPathsThatNoRuleAllows() {
        assertThat(mvc.get().uri("/api/anything-else").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .hasStatus(HttpStatus.FORBIDDEN);
    }
}
